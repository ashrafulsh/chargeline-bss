package dev.chargeline.commerce.adapter;

import dev.chargeline.commerce.domain.CustomerRefused;
import dev.chargeline.platform.core.FieldCipher;
import dev.chargeline.platform.web.EntityTags;
import dev.chargeline.platform.web.Problems;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = {CustomerController.class, NotificationController.class})
class CustomerProblems {

  @ExceptionHandler
  ProblemDetail refused(CustomerRefused refused) {
    return switch (refused.reason()) {
      case UNKNOWN -> of(HttpStatus.NOT_FOUND, "customer.unknown", refused);
      case CHANGED -> EntityTags.stale().getBody();
      case PARENT_CYCLE -> of(HttpStatus.CONFLICT, "customer.parent-cycle", refused);
      case CLOSED -> of(HttpStatus.CONFLICT, "customer.closed", refused);
      case NOT_CLOSED -> of(HttpStatus.CONFLICT, "customer.not-closed", refused);
      case HAS_ACCOUNT -> of(HttpStatus.CONFLICT, "customer.has-account", refused);
      case ERASED -> of(HttpStatus.CONFLICT, "customer.erased", refused);
      case CONTACT_PRIMARY -> of(HttpStatus.CONFLICT, "contact.primary", refused);
      case ACCOUNT_CLOSED -> of(HttpStatus.CONFLICT, "account.closed", refused);
      case ACCOUNT_HAS_LINE -> of(HttpStatus.CONFLICT, "account.has-line", refused);
      case ACCOUNT_NOT_SETTLED -> of(HttpStatus.CONFLICT, "account.not-settled", refused);
      case ACCOUNT_FIXED -> of(HttpStatus.UNPROCESSABLE_CONTENT, "account.currency-fixed", refused);
      case NAME_DIFFERS -> of(HttpStatus.UNPROCESSABLE_CONTENT, "erasure.name-differs", refused);
      case REVEAL_LIMIT -> of(HttpStatus.TOO_MANY_REQUESTS, "reveal.limit", refused);
      case LOOKS_KNOWN -> {
        ProblemDetail problem = of(HttpStatus.CONFLICT, "customer.looks-known", refused);
        problem.setProperty("matches", CustomerBodies.matches(refused.matches()));
        yield problem;
      }
      case INVALID -> {
        ProblemDetail problem = of(HttpStatus.UNPROCESSABLE_CONTENT, "customer.invalid", refused);
        problem.setProperty("errors", OfferBodies.errors(refused.faults()));
        yield problem;
      }
    };
  }

  @ExceptionHandler
  ProblemDetail unreadable(FieldCipher.Unreadable lost) {
    return Problems.of(
        HttpStatus.SERVICE_UNAVAILABLE,
        "field.unreadable",
        "This value cannot be read with the keys there are. The operator of Chargeline was told.");
  }

  private static ProblemDetail of(HttpStatus status, String code, CustomerRefused refused) {
    return Problems.of(status, code, refused.getMessage());
  }
}
