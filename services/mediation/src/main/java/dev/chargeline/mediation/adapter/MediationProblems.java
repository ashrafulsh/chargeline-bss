package dev.chargeline.mediation.adapter;

import dev.chargeline.mediation.domain.FileRefused;
import dev.chargeline.mediation.domain.MediationRefused;
import dev.chargeline.platform.web.Problems;
import java.nio.file.FileSystemException;
import java.util.Locale;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;

@RestControllerAdvice(
    assignableTypes = {FileController.class, SuspenseController.class, DiscardController.class})
class MediationProblems {

  @ExceptionHandler
  ProblemDetail refused(MediationRefused refused) {
    return switch (refused.reason()) {
      case VALUE_MISSING -> of(HttpStatus.BAD_REQUEST, "value-missing", refused);
      case SOURCE_UNKNOWN -> of(HttpStatus.UNPROCESSABLE_CONTENT, "source.unknown", refused);
      case FILE_ALREADY_RECEIVED -> {
        ProblemDetail problem = of(HttpStatus.CONFLICT, "file.already-received", refused);
        problem.setProperty("fileId", refused.file());
        yield problem;
      }
      case FILE_SEQUENCE_USED -> of(HttpStatus.CONFLICT, "file.sequence-used", refused);
      case FILE_TOO_LARGE -> of(HttpStatus.CONTENT_TOO_LARGE, "file.too-large", refused);
      case FILE_EMPTY -> of(HttpStatus.UNPROCESSABLE_CONTENT, "file.empty", refused);
      case STORAGE_FULL -> of(HttpStatus.INSUFFICIENT_STORAGE, "storage.full", refused);
      case FILE_UNKNOWN -> of(HttpStatus.NOT_FOUND, "file.unknown", refused);
      case BATCH_SIZE -> of(HttpStatus.UNPROCESSABLE_CONTENT, "batch.size-invalid", refused);
      case BATCH_TEXT -> of(HttpStatus.UNPROCESSABLE_CONTENT, "batch.text-invalid", refused);
      case SUSPENSE_UNKNOWN -> of(HttpStatus.NOT_FOUND, "suspense.unknown", refused);
      case CHOICE_INVALID -> of(HttpStatus.UNPROCESSABLE_CONTENT, "choice-invalid", refused);
      case FIX_INVALID -> of(HttpStatus.UNPROCESSABLE_CONTENT, "fix-invalid", refused);
      case NOTE_INVALID -> of(HttpStatus.UNPROCESSABLE_CONTENT, "note-invalid", refused);
      case NOTHING_CHOSEN -> of(HttpStatus.CONFLICT, "suspense.nothing-open", refused);
      case REQUEST_UNKNOWN -> of(HttpStatus.NOT_FOUND, "discard-request.unknown", refused);
      case REQUEST_DECIDED -> of(HttpStatus.CONFLICT, "discard-request.decided", refused);
      case FOUR_EYES -> of(HttpStatus.CONFLICT, "four-eyes", refused);
    };
  }

  @ExceptionHandler
  ProblemDetail unreadable(FileRefused refused) {
    String reason = refused.reason().name().substring("FILE_".length()).toLowerCase(Locale.ROOT);
    ProblemDetail problem =
        Problems.of(
            HttpStatus.UNPROCESSABLE_CONTENT,
            "file." + reason.replace('_', '-'),
            "The file cannot be read from line " + refused.line() + " on.");
    problem.setProperty("line", refused.line());
    return problem;
  }

  @ExceptionHandler
  ProblemDetail broken(MultipartException broken) {
    if (broken instanceof MaxUploadSizeExceededException) {
      return refused(new MediationRefused(MediationRefused.Reason.FILE_TOO_LARGE));
    }
    Throwable cause = NestedExceptionUtils.getMostSpecificCause(broken);
    boolean hasNoRoom =
        cause instanceof FileSystemException
            || String.valueOf(cause.getMessage()).contains("No space left");
    return hasNoRoom
        ? refused(new MediationRefused(MediationRefused.Reason.STORAGE_FULL))
        : Problems.of(
            HttpStatus.BAD_REQUEST, "upload-broken", "The upload ended early or cannot be read.");
  }

  static <T> T given(T value) {
    if (value == null) {
      throw new MediationRefused(MediationRefused.Reason.VALUE_MISSING);
    }
    return value;
  }

  private static ProblemDetail of(HttpStatus status, String code, MediationRefused refused) {
    return Problems.of(status, code, refused.getMessage());
  }
}
