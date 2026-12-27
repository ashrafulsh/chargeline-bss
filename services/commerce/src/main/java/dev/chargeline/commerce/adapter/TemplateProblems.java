package dev.chargeline.commerce.adapter;

import dev.chargeline.commerce.domain.TemplateRefused;
import dev.chargeline.platform.web.EntityTags;
import dev.chargeline.platform.web.Problems;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = NotificationController.class)
class TemplateProblems {

  @ExceptionHandler
  ProblemDetail refused(TemplateRefused refused) {
    return switch (refused.reason()) {
      case UNKNOWN -> of(HttpStatus.NOT_FOUND, "template.unknown", refused);
      case EXISTS -> of(HttpStatus.CONFLICT, "template.exists", refused);
      case CHANGED -> EntityTags.stale().getBody();
      case TYPE_UNKNOWN, INVALID -> {
        ProblemDetail problem = of(HttpStatus.UNPROCESSABLE_CONTENT, "template.invalid", refused);
        problem.setProperty("errors", OfferBodies.errors(refused.faults()));
        yield problem;
      }
    };
  }

  private static ProblemDetail of(HttpStatus status, String code, TemplateRefused refused) {
    return Problems.of(status, code, refused.getMessage());
  }
}
