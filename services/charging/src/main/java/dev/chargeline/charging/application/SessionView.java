package dev.chargeline.charging.application;

import dev.chargeline.charging.domain.Notice;
import dev.chargeline.charging.domain.SessionScene.State;
import dev.chargeline.charging.domain.UsageReport.Anomaly;
import dev.chargeline.charging.domain.UsageReport.Kind;
import dev.chargeline.charging.domain.Verdict;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record SessionView(
    UUID id,
    UUID accountId,
    UUID customerId,
    UUID subscriptionId,
    String line,
    String currency,
    State state,
    String chargingId,
    Instant openedAt,
    Instant lastRequestAt,
    Instant closedAt,
    Instant expiresAt,
    String abortReason,
    List<Anomaly> anomalies,
    List<Usage> usage) {

  public record Usage(int ratingGroup, long used, BigDecimal cost) {}

  public record Call(long sequence, Kind kind, Instant at, int status, Verdict verdict) {}

  public record Told(
      Notice reason,
      String state,
      Instant askedAt,
      int tries,
      Instant lastTryAt,
      Integer lastStatus) {}

  public record Detail(SessionView session, List<Call> calls, List<Told> notices) {}
}
