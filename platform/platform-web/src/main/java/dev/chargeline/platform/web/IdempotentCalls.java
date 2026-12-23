package dev.chargeline.platform.web;

import dev.chargeline.platform.core.TenantContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.DefaultTransactionDefinition;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.util.ContentCachingResponseWrapper;
import tools.jackson.databind.json.JsonMapper;

final class IdempotentCalls {

  interface Handling {
    ModelAndView run(HttpServletRequest request, HttpServletResponse response) throws Exception;
  }

  private record Earlier(
      boolean locked, byte[] requestHash, Integer status, String headers, String body) {}

  private static final String HEADER = "Idempotency-Key";
  private static final Pattern KEY = Pattern.compile("[!-~]{1,64}");
  private static final int LARGEST_BODY = 64 * 1024;
  private static final Duration KEPT = Duration.ofHours(48);
  private static final String[] HEADERS = {
    HttpHeaders.CONTENT_TYPE, HttpHeaders.LOCATION, HttpHeaders.ETAG
  };
  private static final JsonMapper JSON = JsonMapper.shared();

  private final JdbcClient database;
  private final PlatformTransactionManager transactions;
  private final Clock clock;

  IdempotentCalls(JdbcClient database, PlatformTransactionManager transactions, Clock clock) {
    this.database = database;
    this.transactions = transactions;
    this.clock = clock;
  }

  ModelAndView handle(HttpServletRequest request, HttpServletResponse response, Handling handling)
      throws Exception {
    String key = request.getHeader(HEADER);
    if (key == null || !KEY.matcher(key).matches()) {
      throw Problems.refusal(
          HttpStatus.BAD_REQUEST,
          "idempotency-key-missing",
          "Send the header Idempotency-Key with 1 to 64 letters, digits or signs and no space.");
    }
    byte[] body = request.getInputStream().readNBytes(LARGEST_BODY + 1);
    if (body.length > LARGEST_BODY) {
      throw Problems.refusal(
          HttpStatus.CONTENT_TOO_LARGE, "request-too-large", "This request is too large.");
    }
    ContentCachingResponseWrapper answer = new ContentCachingResponseWrapper(response);
    TransactionStatus transaction = transactions.getTransaction(new DefaultTransactionDefinition());
    ModelAndView result;
    try {
      result = once(key, hash(request, body), new ReplayedRequest(request, body), answer, handling);
    } catch (Throwable failure) {
      if (!transaction.isCompleted()) {
        transactions.rollback(transaction);
      }
      throw failure;
    }
    if (!isDone(answer)) {
      transaction.setRollbackOnly();
    }
    transactions.commit(transaction);
    answer.copyBodyToResponse();
    return result;
  }

  private ModelAndView once(
      String key,
      byte[] requestHash,
      HttpServletRequest request,
      ContentCachingResponseWrapper answer,
      Handling handling)
      throws Exception {
    UUID tenant = TenantContext.require();
    String principal = Permissions.token().getSubject();
    Earlier earlier = earlier(tenant, principal, key);
    if (!earlier.locked()) {
      throw stillRunning();
    }
    if (earlier.status() != null) {
      if (!Arrays.equals(earlier.requestHash(), requestHash)) {
        throw Problems.refusal(
            HttpStatus.UNPROCESSABLE_CONTENT,
            "idempotency-key-reused",
            "This Idempotency-Key was used for another request. Use a new one.");
      }
      replay(earlier, answer);
      return null;
    }
    ModelAndView result = handling.run(request, answer);
    if (isDone(answer) && store(tenant, principal, key, requestHash, answer) == 0) {
      throw stillRunning();
    }
    return result;
  }

  private static boolean isDone(HttpServletResponse answer) {
    return HttpStatus.valueOf(answer.getStatus()).is2xxSuccessful();
  }

  private Earlier earlier(UUID tenant, String principal, String key) {
    return database
        .sql(
            """
            select taken.locked, r.request_hash, r.status, r.headers, r.body
              from (select pg_try_advisory_xact_lock(hashtextextended(?, 0)) as locked) taken
              left join idempotency_record r
                on r.tenant_id = ? and r.principal = ? and r.key = ? and r.expires_at > ?
            """)
        .params(
            tenant + " " + principal + " " + key,
            tenant,
            principal,
            key,
            Timestamp.from(clock.instant()))
        .query(Earlier.class)
        .single();
  }

  private int store(
      UUID tenant,
      String principal,
      String key,
      byte[] requestHash,
      ContentCachingResponseWrapper answer) {
    Map<String, String> headers = new LinkedHashMap<>();
    for (String name : HEADERS) {
      String value = answer.getHeader(name);
      if (value != null) {
        headers.put(name, value);
      }
    }
    Timestamp now = Timestamp.from(clock.instant());
    return database
        .sql(
            """
            insert into idempotency_record as known
              (tenant_id, principal, key, request_hash, status, headers, body, expires_at)
            values (?, ?, ?, ?, ?, ?, ?, ?)
            on conflict (tenant_id, principal, key) do update
               set request_hash = excluded.request_hash, status = excluded.status,
                   headers = excluded.headers, body = excluded.body,
                   expires_at = excluded.expires_at
             where known.expires_at <= ?
            """)
        .params(
            tenant,
            principal,
            key,
            requestHash,
            answer.getStatus(),
            JSON.writeValueAsString(headers),
            new String(answer.getContentAsByteArray(), StandardCharsets.UTF_8),
            Timestamp.from(clock.instant().plus(KEPT)),
            now)
        .update();
  }

  private static void replay(Earlier earlier, ContentCachingResponseWrapper answer)
      throws IOException {
    answer.setStatus(earlier.status());
    JSON.readTree(earlier.headers())
        .forEachEntry((name, value) -> answer.setHeader(name, value.asString()));
    answer.getOutputStream().write(earlier.body().getBytes(StandardCharsets.UTF_8));
  }

  private static ErrorResponseException stillRunning() {
    return Problems.refusal(
        HttpStatus.CONFLICT,
        "request-in-progress",
        "The same request is still running. Ask again in a moment.");
  }

  private static byte[] hash(HttpServletRequest request, byte[] body) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      String target =
          request.getMethod() + " " + request.getRequestURI() + "?" + request.getQueryString();
      digest.update(target.getBytes(StandardCharsets.UTF_8));
      digest.update((byte) 0);
      return digest.digest(body);
    } catch (NoSuchAlgorithmException missing) {
      throw new IllegalStateException(missing);
    }
  }
}
