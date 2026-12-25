package dev.chargeline.commerce.domain;

import java.util.List;
import java.util.UUID;

public record OrderTask(UUID id, UUID itemId, TaskKind kind, State state, List<UUID> dependsOn) {

  public enum State {
    PENDING,
    READY,
    RUNNING,
    DONE,
    FAILED,
    SKIPPED,
    COMPENSATED
  }

  OrderTask in(State next) {
    return new OrderTask(id, itemId, kind, next, dependsOn);
  }
}
