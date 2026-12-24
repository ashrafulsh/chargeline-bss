package dev.chargeline.commerce.adapter;

import dev.chargeline.commerce.domain.UserRefused;
import dev.chargeline.platform.web.Problems;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@RestControllerAdvice(assignableTypes = UserController.class)
class UserProblems {

  private static final Logger LOG = LoggerFactory.getLogger(UserProblems.class);

  @ExceptionHandler
  ProblemDetail refused(UserRefused refused) {
    return switch (refused.reason()) {
      case INVALID -> Problems.of(HttpStatus.BAD_REQUEST, "user.invalid", refused.getMessage());
      case UNKNOWN -> Problems.of(HttpStatus.NOT_FOUND, "user.unknown", refused.getMessage());
      case NAME_TAKEN -> Problems.of(HttpStatus.CONFLICT, "user.name-taken", refused.getMessage());
      case LAST_ADMIN -> Problems.of(HttpStatus.CONFLICT, "user.last-admin", refused.getMessage());
      case CALLER_LEFT -> Problems.of(HttpStatus.FORBIDDEN, "access.denied", refused.getMessage());
    };
  }

  @ExceptionHandler({RestClientException.class, OAuth2AuthorizationException.class})
  ProblemDetail loginServiceAway(RuntimeException outage) {
    LOG.warn("the login service did not do what was asked: {}", kindOf(outage));
    return Problems.of(
        HttpStatus.SERVICE_UNAVAILABLE,
        "login.unavailable",
        "The login service does not answer. Try again in a moment.");
  }

  private static Object kindOf(RuntimeException outage) {
    return switch (outage) {
      case RestClientResponseException answered -> answered.getStatusCode();
      case OAuth2AuthorizationException refused -> refused.getError().getErrorCode();
      default -> outage.getClass().getSimpleName();
    };
  }
}
