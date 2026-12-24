package dev.chargeline.commerce.adapter;

import dev.chargeline.commerce.domain.OfferRefused;
import dev.chargeline.platform.web.EntityTags;
import dev.chargeline.platform.web.Problems;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = CatalogController.class)
class CatalogProblems {

  @ExceptionHandler
  ProblemDetail refused(OfferRefused refused) {
    return switch (refused.reason()) {
      case UNKNOWN -> of(HttpStatus.NOT_FOUND, "offering.unknown", refused);
      case CODE_TAKEN -> of(HttpStatus.CONFLICT, "offering.code-taken", refused);
      case DRAFT_EXISTS -> of(HttpStatus.CONFLICT, "draft-exists", refused);
      case FROZEN -> of(HttpStatus.CONFLICT, "version-frozen", refused);
      case NOT_PUBLISHED -> of(HttpStatus.CONFLICT, "offering.not-published", refused);
      case CHANGED -> EntityTags.stale().getBody();
      case INVALID, NOT_READY -> {
        ProblemDetail problem = of(HttpStatus.UNPROCESSABLE_CONTENT, "offering.invalid", refused);
        problem.setProperty("errors", OfferBodies.errors(refused.faults()));
        yield problem;
      }
    };
  }

  private static ProblemDetail of(HttpStatus status, String code, OfferRefused refused) {
    return Problems.of(status, code, refused.getMessage());
  }
}
