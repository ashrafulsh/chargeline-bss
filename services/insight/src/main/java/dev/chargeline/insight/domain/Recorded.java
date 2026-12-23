package dev.chargeline.insight.domain;

import dev.chargeline.platform.core.AuditEntry;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record Recorded(
    String service,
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
    Map<String, Object> before,
    Map<String, Object> after,
    Instant at,
    String prevHash,
    String hash) {

  public AuditEntry entry() {
    return new AuditEntry(
        tenantId,
        seq,
        id,
        actorId,
        actorKind,
        role,
        action,
        subjectType,
        subjectId,
        reason,
        sourceIp,
        traceId,
        before,
        after,
        at);
  }
}
