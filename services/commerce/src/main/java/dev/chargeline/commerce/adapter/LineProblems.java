package dev.chargeline.commerce.adapter;

import dev.chargeline.commerce.domain.LineRefused;
import dev.chargeline.platform.web.EntityTags;
import dev.chargeline.platform.web.Problems;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = {SubscriptionController.class, StockController.class})
class LineProblems {

  @ExceptionHandler
  ProblemDetail refused(LineRefused refused) {
    return switch (refused.reason()) {
      case UNKNOWN -> of(HttpStatus.NOT_FOUND, "subscription.unknown", refused);
      case ACCOUNT_UNKNOWN -> of(HttpStatus.NOT_FOUND, "account.unknown", refused);
      case CHANGED -> EntityTags.stale().getBody();
      case REASON_SET -> of(HttpStatus.CONFLICT, "subscription.reason-set", refused);
      case REASON_NOT_SET -> of(HttpStatus.CONFLICT, "subscription.reason-not-set", refused);
      case REASON_NOT_YOURS -> of(HttpStatus.FORBIDDEN, "subscription.reason-not-yours", refused);
      case END_REACHED -> of(HttpStatus.CONFLICT, "subscription.end-reached", refused);
      case CHANGE_WAITS -> of(HttpStatus.CONFLICT, "subscription.change-waiting", refused);
      case TOO_MANY_ADDONS -> of(HttpStatus.CONFLICT, "subscription.too-many-addons", refused);
      case NUMBER_NOT_AVAILABLE -> of(HttpStatus.CONFLICT, "number.not-available", refused);
      case SIM_NOT_AVAILABLE -> of(HttpStatus.CONFLICT, "sim.not-available", refused);
      case ACCESS_NOT_AVAILABLE -> of(HttpStatus.CONFLICT, "access.not-available", refused);
      case ACCOUNT_CLOSED -> of(HttpStatus.CONFLICT, "account.closed", refused);
      case ACTIVATION_AWAY -> of(HttpStatus.SERVICE_UNAVAILABLE, "activation.away", refused);
      case INVALID -> withFaults("subscription.invalid", refused);
      case IMPORT_INVALID -> withFaults("import.invalid", refused);
      case OFFER_NEEDED -> {
        ProblemDetail problem = of(HttpStatus.UNPROCESSABLE_CONTENT, "offer.dependency", refused);
        problem.setProperty("lines", LineBodies.left(refused.lines()));
        yield problem;
      }
      case NOT_ALLOWED -> {
        ProblemDetail problem =
            of(HttpStatus.CONFLICT, "subscription.transition-not-allowed", refused);
        problem.setProperty("state", LineBodies.state(refused.state()));
        problem.setProperty("allowed", LineBodies.actions(refused.allowed()));
        yield problem;
      }
    };
  }

  private static ProblemDetail withFaults(String code, LineRefused refused) {
    ProblemDetail problem = of(HttpStatus.UNPROCESSABLE_CONTENT, code, refused);
    problem.setProperty("errors", OfferBodies.errors(refused.faults()));
    return problem;
  }

  private static ProblemDetail of(HttpStatus status, String code, LineRefused refused) {
    return Problems.of(status, code, refused.getMessage());
  }
}
