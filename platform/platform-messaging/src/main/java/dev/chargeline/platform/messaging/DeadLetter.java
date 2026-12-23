package dev.chargeline.platform.messaging;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonInclude.Include;
import java.time.Instant;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

@JsonInclude(Include.NON_NULL)
record DeadLetter(
    String id,
    String target,
    String consumer,
    String type,
    UUID tenantId,
    String key,
    Instant occurredAt,
    Instant failedAt,
    Integer tries,
    String reason,
    JsonNode data) {

  static final SensitiveFields SENSITIVE = new SensitiveFields();

  static DeadLetter of(
      String id,
      String target,
      String consumer,
      Instant failedAt,
      Integer tries,
      String reason,
      String body) {
    try {
      Envelope message = Envelope.read(body);
      return new DeadLetter(
          id,
          target,
          consumer,
          message.type(),
          message.tenantId(),
          message.key(),
          message.occurredAt(),
          failedAt,
          tries,
          reason,
          SENSITIVE.masked(message));
    } catch (MessageRefused unreadable) {
      return new DeadLetter(
          id, target, consumer, null, null, null, null, failedAt, tries, reason, null);
    }
  }
}
