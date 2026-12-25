package dev.chargeline.commerce.application;

import dev.chargeline.commerce.domain.CustomerSegment;
import dev.chargeline.commerce.domain.FalloutCode;
import dev.chargeline.commerce.domain.FalloutState;
import dev.chargeline.commerce.domain.Repair;
import dev.chargeline.commerce.domain.TaskKind;
import java.time.Instant;
import java.util.UUID;

public record CaseRow(
    UUID id,
    long version,
    UUID orderId,
    String orderNumber,
    UUID taskId,
    UUID itemId,
    TaskKind task,
    FalloutCode code,
    boolean compensation,
    FalloutState state,
    String assignee,
    Instant dueAt,
    Repair repair,
    String reason,
    String reference,
    Instant openedAt,
    Instant resolvedAt,
    String customer,
    CustomerSegment segment,
    String line,
    boolean hasANumber,
    int attempts,
    String lastError) {

  boolean isOpen() {
    return state != FalloutState.RESOLVED;
  }
}
