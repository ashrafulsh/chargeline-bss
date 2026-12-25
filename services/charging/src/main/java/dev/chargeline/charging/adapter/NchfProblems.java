package dev.chargeline.charging.adapter;

import dev.chargeline.charging.adapter.NchfRefused.Cause;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.ProblemDetail;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(assignableTypes = NchfController.class)
class NchfProblems {

  private static final String LOCK_NOT_AVAILABLE = "55P03";

  @ExceptionHandler(PessimisticLockingFailureException.class)
  ProblemDetail busy() {
    return congested();
  }

  @ExceptionHandler(UncategorizedSQLException.class)
  ProblemDetail lockTimedOut(UncategorizedSQLException failed) {
    if (failed.getSQLException() != null
        && LOCK_NOT_AVAILABLE.equals(failed.getSQLException().getSQLState())) {
      return busy();
    }
    throw failed;
  }

  @ExceptionHandler
  ProblemDetail refused(NchfRefused refused) {
    return document(refused);
  }

  static ProblemDetail congested() {
    return document(new NchfRefused(Cause.NF_SERVICE_CONGESTION_RISK));
  }

  private static ProblemDetail document(NchfRefused refused) {
    ProblemDetail problem =
        ProblemDetail.forStatusAndDetail(refused.why().status(), refused.getMessage());
    if (refused.why() != Cause.TOO_LARGE) {
      problem.setProperty("cause", refused.why().name());
    }
    return problem;
  }
}
