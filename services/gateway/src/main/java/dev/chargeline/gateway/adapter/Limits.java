package dev.chargeline.gateway.adapter;

import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

final class Limits extends OncePerRequestFilter {

  private static final int CALLS = 100;
  private static final Duration CALLS_WITHIN = Duration.ofSeconds(10);
  private static final Duration LOGINS_WITHIN = Duration.ofMinutes(1);
  private static final long MEBIBYTE = 1024L * 1024;
  private static final RedisScript<Long> MILLISECONDS_TO_WAIT =
      RedisScript.of(
          """
          if redis.call('incr', KEYS[1]) == 1 then
            redis.call('pexpire', KEYS[1], ARGV[2])
          elseif tonumber(redis.call('get', KEYS[1])) > tonumber(ARGV[1]) then
            return redis.call('pttl', KEYS[1])
          end
          return 0
          """,
          Long.class);

  private final StringRedisTemplate redis;
  private final HandlerExceptionResolver problems;
  private final MeterRegistry metrics;
  private final int logins;

  Limits(
      StringRedisTemplate redis,
      HandlerExceptionResolver problems,
      MeterRegistry metrics,
      int logins) {
    this.redis = redis;
    this.problems = problems;
    this.metrics = metrics;
    this.logins = logins;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    if (LoginStart.PATH.equals(request.getRequestURI())) {
      String use = request.getHeader("Sec-Fetch-Dest");
      if (use != null && !"document".equals(use)) {
        refuse(
            request,
            response,
            HttpStatus.FORBIDDEN,
            "request.foreign",
            "A sign-in starts in its own page, not inside another one.");
        return;
      }
      if (toWait("login:" + request.getRemoteAddr(), logins, LOGINS_WITHIN) > 0) {
        metrics.counter("cl.login", "result", "limited").increment();
        response.sendRedirect(
            LoginStart.pageWithReason("limited", ReturnPath.of(request.getParameter("return"))));
        return;
      }
    } else if (request.getContentLengthLong() > longestBody(request)) {
      refuse(
          request,
          response,
          HttpStatus.CONTENT_TOO_LARGE,
          "body.too-large",
          "This request may carry %d MiB at most.".formatted(longestBody(request) / MEBIBYTE));
      return;
    } else if (request.getHeader(HttpHeaders.TRANSFER_ENCODING) != null) {
      refuse(
          request,
          response,
          HttpStatus.LENGTH_REQUIRED,
          "body.length-required",
          "The request must say how long its body is.");
      return;
    } else {
      Authentication person = SecurityContextHolder.getContext().getAuthentication();
      long wait =
          person instanceof OAuth2AuthenticationToken
              ? toWait("person:" + person.getName(), CALLS, CALLS_WITHIN)
              : 0;
      if (wait > 0) {
        response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(Math.ceilDiv(wait, 1000)));
        refuse(
            request,
            response,
            HttpStatus.TOO_MANY_REQUESTS,
            "limit.requests",
            "These are too many requests in a short time. Wait a few seconds and try again.");
        return;
      }
    }
    chain.doFilter(request, response);
  }

  private static long longestBody(HttpServletRequest request) {
    return UsageUpload.is(request.getMethod(), request.getRequestURI())
        ? UsageUpload.LONGEST_BODY
        : MEBIBYTE;
  }

  private long toWait(String who, int most, Duration within) {
    return redis.execute(
        MILLISECONDS_TO_WAIT,
        List.of("cl:rl:" + who),
        Integer.toString(most),
        Long.toString(within.toMillis()));
  }

  private void refuse(
      HttpServletRequest request,
      HttpServletResponse response,
      HttpStatus status,
      String code,
      String detail) {
    problems.resolveException(request, response, null, Problems.refusal(status, code, detail));
  }
}
