package dev.chargeline.charging.adapter;

import dev.chargeline.charging.adapter.NchfRefused.Cause;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(assignableTypes = NchfController.class)
class NchfProblems {

  @ExceptionHandler
  ProblemDetail refused(NchfRefused refused) {
    ProblemDetail problem =
        ProblemDetail.forStatusAndDetail(refused.why().status(), refused.getMessage());
    if (refused.why() != Cause.TOO_LARGE) {
      problem.setProperty("cause", refused.why().name());
    }
    return problem;
  }
}
