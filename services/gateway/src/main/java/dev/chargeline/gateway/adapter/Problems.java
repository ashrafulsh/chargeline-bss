package dev.chargeline.gateway.adapter;

import java.net.URI;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.client.ResourceAccessException;

@RestControllerAdvice
class Problems {

  private static final Logger LOG = LoggerFactory.getLogger(Problems.class);

  @ExceptionHandler
  ProblemDetail serviceUnavailable(ResourceAccessException outage) {
    LOG.warn(
        "a service behind the gateway does not answer: {}",
        outage.getMostSpecificCause().getClass().getSimpleName());
    return serviceUnavailable().getBody();
  }

  static ErrorResponseException serviceUnavailable() {
    return refusal(
        HttpStatus.SERVICE_UNAVAILABLE,
        "service-unavailable",
        "This part of Chargeline does not answer. Try again in a moment.");
  }

  static ErrorResponseException loginRequired() {
    return refusal(HttpStatus.UNAUTHORIZED, "login.required", "Sign in first.");
  }

  static ErrorResponseException refusal(HttpStatus status, String code, String detail) {
    return new ErrorResponseException(status, of(status, code, detail), null);
  }

  private static ProblemDetail of(HttpStatus status, String code, String detail) {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
    problem.setType(URI.create("urn:chargeline:problem:" + code));
    return problem;
  }
}
