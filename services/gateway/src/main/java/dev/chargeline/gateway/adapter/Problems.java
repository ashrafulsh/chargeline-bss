package dev.chargeline.gateway.adapter;

import java.net.URI;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.client.ResourceAccessException;

@RestControllerAdvice
class Problems {

  private static final Logger LOG = LoggerFactory.getLogger(Problems.class);

  @ExceptionHandler
  ProblemDetail serviceUnavailable(ResourceAccessException outage) {
    LOG.warn("a service behind the gateway does not answer: {}", outage.getMessage());
    ProblemDetail problem =
        ProblemDetail.forStatusAndDetail(
            HttpStatus.SERVICE_UNAVAILABLE,
            "This part of Chargeline does not answer. Try again in a moment.");
    problem.setType(URI.create("urn:chargeline:problem:service-unavailable"));
    return problem;
  }
}
