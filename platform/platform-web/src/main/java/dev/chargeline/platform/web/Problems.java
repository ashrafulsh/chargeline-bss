package dev.chargeline.platform.web;

import java.net.URI;
import java.sql.SQLException;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
public class Problems extends ResponseEntityExceptionHandler {

  private static final String LOCK_NOT_AVAILABLE = "55P03";
  private static final Logger LOG = LoggerFactory.getLogger(Problems.class);
  private static final Set<String> CANNOT_BE_STORED_AS_TEXT = Set.of("22021", "22P05");

  @ExceptionHandler({
    DataAccessResourceFailureException.class,
    CannotCreateTransactionException.class
  })
  ProblemDetail databaseUnavailable(Exception outage) {
    LOG.warn("database cannot be reached", outage);
    return of(
        HttpStatus.SERVICE_UNAVAILABLE,
        "database-unavailable",
        "The database cannot be reached. Try again in a moment.");
  }

  @ExceptionHandler(PessimisticLockingFailureException.class)
  ProblemDetail rowBusy(DataAccessException waitedTooLong) {
    LOG.warn("a lock was not free in time", waitedTooLong);
    return of(
        HttpStatus.CONFLICT,
        "changing-now",
        "Somebody else is changing the same data. Try again in a moment.");
  }

  @ExceptionHandler(UncategorizedSQLException.class)
  ProblemDetail lockTimedOut(UncategorizedSQLException failed) {
    if (failed.getSQLException() != null
        && LOCK_NOT_AVAILABLE.equals(failed.getSQLException().getSQLState())) {
      return rowBusy(failed);
    }
    throw failed;
  }

  @ExceptionHandler(DataIntegrityViolationException.class)
  ProblemDetail textInvalid(DataIntegrityViolationException refused) {
    if (refused.getRootCause() instanceof SQLException cause
        && CANNOT_BE_STORED_AS_TEXT.contains(cause.getSQLState())) {
      return of(
          HttpStatus.BAD_REQUEST, "text-invalid", "A text has a character that cannot be stored.");
    }
    throw refused;
  }

  public static ProblemDetail of(HttpStatus status, String code, String detail) {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
    problem.setType(URI.create("urn:chargeline:problem:" + code));
    return problem;
  }

  public static ErrorResponseException refusal(HttpStatus status, String code, String detail) {
    return new ErrorResponseException(status, of(status, code, detail), null);
  }
}
