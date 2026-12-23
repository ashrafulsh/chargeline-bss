package dev.chargeline.platform.messaging;

import java.time.Instant;
import java.util.UUID;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

public record Envelope(
    UUID id,
    String type,
    int schemaVersion,
    UUID tenantId,
    Instant occurredAt,
    String key,
    JsonNode data) {

  static final JsonMapper JSON =
      JsonMapper.builder()
          .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
          .changeDefaultPropertyInclusion(
              ignored ->
                  com.fasterxml.jackson.annotation.JsonInclude.Value.construct(
                      com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL,
                      com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL))
          .build();

  public <T> T as(Class<T> type) {
    return JSON.treeToValue(data, type);
  }

  static Envelope read(String text) {
    Envelope envelope;
    try {
      envelope = JSON.readValue(text, Envelope.class);
    } catch (JacksonException unreadable) {
      throw new MessageRefused("The message is not an envelope.");
    }
    if (envelope == null
        || envelope.id == null
        || envelope.type == null
        || envelope.tenantId == null
        || envelope.data == null) {
      throw new MessageRefused("The envelope lacks its id, type, tenant or data.");
    }
    return envelope;
  }
}
