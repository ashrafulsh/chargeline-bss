package dev.chargeline.sandbox.adapter;

import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.sandbox.application.Networks;
import dev.chargeline.sandbox.application.NoAnswerInTime;
import dev.chargeline.sandbox.domain.Answer;
import dev.chargeline.sandbox.domain.Command;
import dev.chargeline.sandbox.domain.Line;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/network/{operator}")
@TenantSource(TenantSource.Kind.SERVICE_PATH)
class NetworkController {

  record Lines(List<Line> items) {}

  private static final int MOST = 500;
  private static final String BEFORE_ALL = "00000000-0000-0000-0000-000000000000";

  private final Networks networks;

  NetworkController(Networks networks) {
    this.networks = networks;
  }

  @PostMapping("/commands")
  ResponseEntity<Answer> command(@PathVariable UUID operator, @RequestBody Command command) {
    if (command.commandId() == null
        || command.lineRef() == null
        || command.kind() == null
        || command.lineSeq() < 1) {
      return ResponseEntity.badRequest().build();
    }
    Answer answer = networks.send(operator, command);
    return ResponseEntity.status(statusOf(answer)).body(answer);
  }

  @GetMapping("/commands/{id}")
  ResponseEntity<Answer> answer(@PathVariable UUID operator, @PathVariable String id) {
    return ResponseEntity.of(networks.answerTo(operator, id));
  }

  @GetMapping("/subscribers")
  Lines lines(
      @PathVariable UUID operator,
      @RequestParam(defaultValue = BEFORE_ALL) UUID after,
      @RequestParam(defaultValue = "100") int limit) {
    return new Lines(networks.lines(operator, after, Math.clamp(limit, 1, MOST)));
  }

  @GetMapping("/subscribers/{lineRef}")
  ResponseEntity<Line> line(@PathVariable UUID operator, @PathVariable UUID lineRef) {
    return ResponseEntity.of(networks.line(operator, lineRef));
  }

  @ExceptionHandler(NoAnswerInTime.class)
  ProblemDetail silent(NoAnswerInTime silent) {
    return ProblemDetail.forStatusAndDetail(HttpStatus.GATEWAY_TIMEOUT, silent.getMessage());
  }

  private static HttpStatus statusOf(Answer answer) {
    return switch (answer.code()) {
      case Answer.DONE -> HttpStatus.OK;
      case Answer.PROFILE -> HttpStatus.UNPROCESSABLE_CONTENT;
      default -> HttpStatus.CONFLICT;
    };
  }
}
