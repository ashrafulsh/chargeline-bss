package dev.chargeline.mediation.application;

import dev.chargeline.mediation.domain.FileLine.Usage;
import dev.chargeline.mediation.domain.Suspicion;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

record Entry(
    UUID suspenseId,
    Source source,
    UUID fileId,
    Usage raw,
    Fix fix,
    Suspicion reason,
    Instant receivedAt,
    LocalDate countedDay) {

  record Source(UUID id, String code, boolean overlapsLive) {}

  static Entry fresh(Source source, UUID fileId, Usage raw, Instant now) {
    return new Entry(null, source, fileId, raw, Fix.NONE, null, now, null);
  }

  Usage usage() {
    return fix.over(raw);
  }
}
