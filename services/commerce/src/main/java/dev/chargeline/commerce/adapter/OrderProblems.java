package dev.chargeline.commerce.adapter;

import dev.chargeline.commerce.application.OrderRefused;
import dev.chargeline.platform.web.EntityTags;
import dev.chargeline.platform.web.Problems;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(
    assignableTypes = {
      OrderController.class,
      FalloutController.class,
      SubscriptionController.class
    })
class OrderProblems {

  @ExceptionHandler
  ProblemDetail refused(OrderRefused refused) {
    return switch (refused.reason()) {
      case UNKNOWN -> of(HttpStatus.NOT_FOUND, "order.unknown", refused);
      case ACCOUNT_UNKNOWN -> of(HttpStatus.NOT_FOUND, "account.unknown", refused);
      case ACCOUNT_CLOSED -> of(HttpStatus.CONFLICT, "account.closed", refused);
      case CHANGED -> EntityTags.stale().getBody();
      case NOT_A_DRAFT -> of(HttpStatus.CONFLICT, "order.not-a-draft", refused);
      case NOT_HELD -> of(HttpStatus.CONFLICT, "order.not-held", refused);
      case PRICE_NOT_SHOWN -> of(HttpStatus.CONFLICT, "order.price-not-shown", refused);
      case PRICE_CHANGED -> withPrices(refused);
      case LINE_BUSY -> withOrder("order.line-busy", refused);
      case LINE_WAITING -> withOrder("order.line-waiting", refused);
      case NOT_OPEN -> of(HttpStatus.CONFLICT, "order.not-open", refused);
      case STAFF_ONLY -> of(HttpStatus.FORBIDDEN, "order.staff-only", refused);
      case STATE_ORDER -> of(HttpStatus.CONFLICT, "order.state-order", refused);
      case PAST_THE_RETURN -> of(HttpStatus.CONFLICT, "order.past-point-of-no-return", refused);
      case REPLACES_ANOTHER -> of(HttpStatus.CONFLICT, "order.replaces-another", refused);
      case CASE_UNKNOWN -> of(HttpStatus.NOT_FOUND, "fallout.unknown", refused);
      case CASE_CLOSED -> of(HttpStatus.CONFLICT, "fallout.closed", refused);
      case REPAIR_NOT_ALLOWED -> of(HttpStatus.CONFLICT, "fallout.repair-not-allowed", refused);
      case REPAIR_INCOMPLETE -> withFaults("fallout.repair-incomplete", refused);
      case ITEMS_INVALID -> withFaults("order.items-invalid", refused);
      case NOT_POSSIBLE -> {
        ProblemDetail problem = withFaults("order.not-possible", refused);
        if (!refused.numbers().isEmpty()) {
          problem.setProperty(
              "numbers", refused.numbers().stream().map(LineBodies::number).toList());
        }
        yield problem;
      }
    };
  }

  private static ProblemDetail withPrices(OrderRefused refused) {
    ProblemDetail problem = of(HttpStatus.CONFLICT, "order.price-changed", refused);
    problem.setProperty("shown", OrderBodies.price(refused.shown()));
    problem.setProperty("current", OrderBodies.price(refused.current()));
    return problem;
  }

  private static ProblemDetail withOrder(String code, OrderRefused refused) {
    ProblemDetail problem = of(HttpStatus.CONFLICT, code, refused);
    problem.setProperty("orderId", refused.other());
    return problem;
  }

  private static ProblemDetail withFaults(String code, OrderRefused refused) {
    ProblemDetail problem = of(HttpStatus.UNPROCESSABLE_CONTENT, code, refused);
    problem.setProperty("errors", OfferBodies.errors(refused.faults()));
    return problem;
  }

  private static ProblemDetail of(HttpStatus status, String code, OrderRefused refused) {
    return Problems.of(status, code, refused.getMessage());
  }
}
