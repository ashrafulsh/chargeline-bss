package dev.chargeline.charging.domain;

import dev.chargeline.charging.domain.ChargingRefused.Reason;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record RerateJob(
    UUID id,
    List<UUID> accountIds,
    UUID offeringVersionId,
    UUID newOfferingVersionId,
    Instant from,
    Instant to,
    String reason,
    boolean dryRun,
    State state,
    String requestedBy,
    Instant requestedAt,
    String approvedBy,
    Instant approvedAt,
    Integer charges,
    BigDecimal oldSum,
    BigDecimal newSum,
    BigDecimal unfundedUnits,
    int doneCharges,
    BigDecimal doneOldSum,
    BigDecimal doneNewSum,
    UUID lastAccountId,
    UUID lastMatchId,
    String failure,
    Instant finishedAt,
    String currency,
    String offer,
    String newOffer) {

  private static final Duration OLDEST = Duration.ofDays(91);

  public enum State {
    PLANNED,
    COMPARED,
    APPROVED,
    RUNNING,
    DONE,
    FAILED
  }

  public void mayBeApprovedBy(String person, Instant now) {
    if (state != State.COMPARED || dryRun) {
      throw new ChargingRefused(Reason.RERATING_NOT_WAITING);
    }
    if (requestedBy.equals(person)) {
      throw new ChargingRefused(Reason.FOUR_EYES);
    }
    if (from.isBefore(now.minus(OLDEST))) {
      throw new ChargingRefused(Reason.RERATING_DAYS);
    }
  }

  public boolean isToBeRun() {
    return state == State.APPROVED || state == State.RUNNING;
  }
}
