package dev.chargeline.platform.web;

import static dev.chargeline.platform.test.TestIdentity.LARKFIELD;
import static dev.chargeline.platform.test.TestIdentity.QUILLON;
import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.platform.core.TenantContext;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.transaction.support.TransactionTemplate;

class IdempotencyIT extends RulesTest {

  @Autowired private JdbcClient database;
  @Autowired private TransactionTemplate transaction;

  @Test
  void theSameCallAgainGetsTheStoredAnswer() {
    String key = fresh();
    String name = fresh();

    EntityExchangeResult<String> first = post(key, label(name));
    EntityExchangeResult<String> again = post(key, label(name));

    assertThat(first.getStatus().value()).isEqualTo(201);
    assertThat(again.getStatus().value()).isEqualTo(201);
    assertThat(again.getResponseBody()).isEqualTo(first.getResponseBody()).contains(name);
    for (String header :
        List.of(HttpHeaders.LOCATION, HttpHeaders.ETAG, HttpHeaders.CONTENT_TYPE)) {
      assertThat(again.getResponseHeaders().get(header))
          .isNotEmpty()
          .isEqualTo(first.getResponseHeaders().get(header));
    }
    assertThat(count(LARKFIELD, name)).isEqualTo(1);
  }

  @Test
  void twentyCallsAtOnceCreateOneRow() throws Exception {
    String key = fresh();
    String name = "slow" + fresh();
    List<EntityExchangeResult<String>> answers = new ArrayList<>();
    try (ExecutorService callers = Executors.newFixedThreadPool(20)) {
      List<Future<EntityExchangeResult<String>>> calls = new ArrayList<>();
      for (int i = 0; i < 20; i++) {
        calls.add(callers.submit(() -> post(key, label(name))));
      }
      for (Future<EntityExchangeResult<String>> call : calls) {
        answers.add(call.get());
      }
    }

    assertThat(count(LARKFIELD, name)).isEqualTo(1);
    assertThat(answers)
        .filteredOn(answer -> answer.getStatus().value() != 201)
        .isNotEmpty()
        .allSatisfy(answer -> refused(answer, 409, "request-in-progress"));
    assertThat(answers)
        .filteredOn(answer -> answer.getStatus().value() == 201)
        .isNotEmpty()
        .extracting(EntityExchangeResult::getResponseBody)
        .containsOnly(post(key, label(name)).getResponseBody());
  }

  @Test
  void whoReadsTheTableCannotTestAGuessOfTheRequest() throws Exception {
    String key = fresh();
    String body = label(fresh());
    post(key, body);

    byte[] stored =
        TenantContext.call(
            LARKFIELD,
            () ->
                transaction.execute(
                    status ->
                        database
                            .sql("select request_hash from idempotency_record where key = ?")
                            .param(key)
                            .query(byte[].class)
                            .single()));

    assertThat(stored)
        .hasSize(32)
        .isNotEqualTo(
            MessageDigest.getInstance("SHA-256")
                .digest(("POST /rules?null\0" + body).getBytes(StandardCharsets.UTF_8)));
  }

  @Test
  void theSameKeyWithOtherWordsIsRefused() {
    String key = fresh();
    String name = fresh();
    post(key, label(name));

    refused(post(key, label(name + "x")), 422, "idempotency-key-reused");

    assertThat(count(LARKFIELD, name + "x")).isZero();
  }

  @Test
  void aKeyBelongsToOnePersonOfOneOperator() {
    String key = fresh();
    String name = fresh();

    post(key, label(name));
    post(administrator(LARKFIELD, fresh()), key, label(name));
    post(administrator(QUILLON, SOMEBODY), key, label(name));

    assertThat(count(LARKFIELD, name)).isEqualTo(2);
    assertThat(count(QUILLON, name)).isEqualTo(1);
  }

  @Test
  void aKeyThatIsMissingOrUnusableIsRefused() {
    refused(post(null, label("x")), 400, "idempotency-key-missing");
    refused(post("", label("x")), 400, "idempotency-key-missing");
    refused(post("k".repeat(65), label("x")), 400, "idempotency-key-missing");
    refused(post("two words", label("x")), 400, "idempotency-key-missing");
    assertThat(post("k".repeat(28) + fresh(), label(fresh())).getStatus().value()).isEqualTo(201);
  }

  @Test
  void aFailureLeavesNothingAndTheKeyStaysFree() {
    String key = fresh();
    String name = "refused" + fresh();

    assertThat(post(key, label(name)).getStatus().value()).isEqualTo(500);
    assertThat(count(LARKFIELD, name)).isZero();

    String better = fresh();
    assertThat(post(key, label(better)).getStatus().value()).isEqualTo(201);
    assertThat(count(LARKFIELD, better)).isEqualTo(1);
  }

  @Test
  void anAnswerThatDeclinesLeavesNothingEither() {
    String key = fresh();
    String name = "declined" + fresh();

    assertThat(post(key, label(name)).getStatus().value()).isEqualTo(409);
    assertThat(count(LARKFIELD, name)).isZero();
    assertThat(post(key, label(fresh())).getStatus().value()).isEqualTo(201);
  }

  @Test
  void aMethodWithoutAnOperatorCannotPromiseIt() {
    EntityExchangeResult<String> answer =
        call(
            HttpMethod.POST,
            "/rules/of-all",
            IDENTITY.withoutTenant("platform-admin"),
            "",
            headers -> headers.set("Idempotency-Key", fresh()));

    assertThat(answer.getStatus().value()).isEqualTo(500);
  }

  @Test
  void anExpiredKeyMayBeUsedAgain() {
    String key = fresh();
    post(key, label(fresh()));
    TenantContext.call(
        LARKFIELD,
        () ->
            transaction.execute(
                status ->
                    database
                        .sql(
                            "update idempotency_record set expires_at = now() - interval '1 second'"
                                + " where key = ?")
                        .param(key)
                        .update()));
    String name = fresh();

    assertThat(post(key, label(name)).getStatus().value()).isEqualTo(201);
    assertThat(post(key, label(name)).getStatus().value()).isEqualTo(201);

    assertThat(count(LARKFIELD, name)).isEqualTo(1);
  }

  @Test
  void aBodyThatIsTooLargeIsRefused() {
    refused(post(fresh(), label("x".repeat(70_000))), 413, "request-too-large");
  }

  @Test
  void whoMayNotCallLearnsNothingAboutTheKey() {
    String key = fresh();
    post(key, label(fresh()));

    refused(post(IDENTITY.staff(LARKFIELD, "agent"), key, label(fresh())), 403, "access.denied");
  }

  static void refused(EntityExchangeResult<String> answer, int status, String code) {
    assertThat(answer.getStatus().value()).isEqualTo(status);
    assertThat(answer.getResponseBody()).contains("urn:chargeline:problem:" + code);
  }
}
