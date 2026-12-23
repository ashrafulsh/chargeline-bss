package dev.chargeline.commerce.adapter;

import dev.chargeline.commerce.domain.NoticeRefused;
import java.net.URI;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
class Problems {

  private static final Logger LOG = LoggerFactory.getLogger(Problems.class);

  @ExceptionHandler
  ProblemDetail refused(NoticeRefused refused) {
    return problem(HttpStatus.BAD_REQUEST, refused.code(), refused.getMessage());
  }

  @ExceptionHandler
  ProblemDetail databaseUnavailable(DataAccessResourceFailureException outage) {
    LOG.warn("database cannot be reached", outage);
    return problem(
        HttpStatus.SERVICE_UNAVAILABLE,
        "database-unavailable",
        "The database cannot be reached. Try again in a moment.");
  }

  private static ProblemDetail problem(HttpStatus status, String code, String detail) {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
    problem.setType(URI.create("urn:chargeline:problem:" + code));
    return problem;
  }
}
