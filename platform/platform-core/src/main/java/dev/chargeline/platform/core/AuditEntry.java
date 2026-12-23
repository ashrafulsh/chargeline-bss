package dev.chargeline.platform.core;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public record AuditEntry(
    UUID tenantId,
    long seq,
    UUID id,
    String actorId,
    String actorKind,
    String role,
    String action,
    String subjectType,
    String subjectId,
    String reason,
    String sourceIp,
    String traceId,
    Map<String, ?> before,
    Map<String, ?> after,
    Instant at) {

  private static final DateTimeFormatter MICROSECONDS =
      DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSSSSS'Z'").withZone(ZoneOffset.UTC);

  public Map<String, Object> fields() {
    Map<String, Object> fields = new HashMap<>();
    fields.put("tenantId", tenantId.toString());
    fields.put("seq", seq);
    fields.put("id", id.toString());
    fields.put("actorId", actorId);
    fields.put("actorKind", actorKind);
    fields.put("role", role);
    fields.put("action", action);
    fields.put("subjectType", subjectType);
    fields.put("subjectId", subjectId);
    fields.put("reason", reason);
    fields.put("sourceIp", sourceIp);
    fields.put("traceId", traceId);
    fields.put("before", before);
    fields.put("after", after);
    fields.put("at", MICROSECONDS.format(at));
    return fields;
  }
}
