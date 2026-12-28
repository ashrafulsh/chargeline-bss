package dev.chargeline.mediation.application;

import dev.chargeline.mediation.domain.MediationRefused;
import dev.chargeline.mediation.domain.MediationRefused.Reason;
import dev.chargeline.mediation.domain.Suspicion;
import java.util.List;
import java.util.UUID;

public record Choice(List<UUID> ids, Suspicion reason) {

  static final int MOST = 10_000;

  public Choice {
    ids = ids == null ? List.of() : ids.stream().distinct().toList();
    if (ids.isEmpty() == (reason == null) || ids.size() > MOST) {
      throw new MediationRefused(Reason.CHOICE_INVALID);
    }
  }

  UUID[] array() {
    return ids.isEmpty() ? null : ids.toArray(UUID[]::new);
  }

  String reasonName() {
    return reason == null ? null : reason.name();
  }

  String subject() {
    return ids.size() == 1 ? ids.getFirst().toString() : reason == null ? "chosen" : reason.name();
  }
}
