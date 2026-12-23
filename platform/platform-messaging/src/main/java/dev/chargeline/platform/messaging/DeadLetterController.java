package dev.chargeline.platform.messaging;

import dev.chargeline.platform.core.Permission;
import dev.chargeline.platform.core.RequiresPermission;
import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import dev.chargeline.platform.web.Cursors;
import dev.chargeline.platform.web.Problems;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@TenantSource(Kind.PLATFORM)
@RequestMapping("/api/${spring.application.name}/v1/ops/dead-letters")
class DeadLetterController {

  record Replay(String reason) {}

  private static final Logger LOG = LoggerFactory.getLogger(DeadLetterController.class);
  private static final Pattern REASON =
      Pattern.compile(
          "(?=.*[^\\s\\u00a0])[^\\p{Cntrl}\\u0080-\\u009f\\u2028-\\u202e\\u2066-\\u2069]{3,500}");

  private final DeadLetters letters;

  DeadLetterController(DeadLetters letters) {
    this.letters = letters;
  }

  @RequiresPermission(Permission.OPS_DEADLETTER)
  @GetMapping
  DeadLetters.Page list(
      @RequestParam String source, @RequestParam(required = false) Integer limit) {
    int size = Cursors.size(limit);
    return switch (source) {
      case "kafka" -> letters.ofEvents(size);
      case "rabbit" -> letters.ofJobs(size);
      default ->
          throw Problems.refusal(
              HttpStatus.BAD_REQUEST, "source-unknown", "The source is kafka or rabbit.");
    };
  }

  @RequiresPermission(Permission.OPS_DEADLETTER)
  @PostMapping("/{id}/replay")
  ResponseEntity<Void> replay(
      @PathVariable String id, @RequestBody Replay replay, Authentication caller) {
    if (replay.reason() == null || !REASON.matcher(replay.reason()).matches()) {
      throw Problems.refusal(
          HttpStatus.BAD_REQUEST, "reason-missing", "Give a reason with 3 to 500 letters.");
    }
    return switch (letters.replay(id, replay.reason())) {
      case DONE -> {
        LOG.info("{} replayed dead letter {}: {}", caller.getName(), id, replay.reason());
        yield ResponseEntity.noContent().build();
      }
      case UNKNOWN ->
          throw Problems.refusal(
              HttpStatus.NOT_FOUND,
              "dead-letter.unknown",
              "This dead letter is not there any more.");
      case STILL_FAILS ->
          throw Problems.refusal(
              HttpStatus.UNPROCESSABLE_CONTENT,
              "dead-letter.still-fails",
              "The message failed again and stays here. The cause has to be repaired first.");
    };
  }

  @ExceptionHandler({
    org.springframework.kafka.KafkaException.class,
    org.apache.kafka.common.KafkaException.class,
    AmqpException.class
  })
  ProblemDetail brokerAway(RuntimeException away) {
    LOG.warn("the dead letters cannot be reached", away);
    return Problems.of(
        HttpStatus.SERVICE_UNAVAILABLE,
        "broker-unavailable",
        "The message broker cannot be reached. Try again in a moment.");
  }
}
