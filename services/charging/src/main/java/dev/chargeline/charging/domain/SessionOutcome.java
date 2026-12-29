package dev.chargeline.charging.domain;

import dev.chargeline.charging.domain.SessionScene.Place;
import dev.chargeline.charging.domain.SessionScene.Session;
import dev.chargeline.charging.domain.UsageReport.Anomaly;
import dev.chargeline.charging.domain.UsageReport.Identity;
import dev.chargeline.charging.domain.UsageReport.Kind;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public record SessionOutcome(Verdict verdict, boolean again, Set<Anomaly> anomalies, Work work) {

  public enum End {
    SETTLED,
    RELEASED
  }

  public enum Unpaid {
    FUNDS,
    CAP,
    NO_PRICE,
    NO_LINE
  }

  public record Ended(UUID id, End state) {}

  public record Reserved(
      UUID id, int ratingGroup, UUID bucketId, BigDecimal units, BigDecimal money, UUID priceRef) {}

  public record Unfunded(
      UUID id,
      Unpaid reason,
      UUID sessionId,
      UUID matchId,
      UUID accountId,
      String subscriberToken,
      int ratingGroup,
      long units,
      BigDecimal valueAtList,
      String sourceRef,
      int ratingVersion,
      Instant at) {}

  public record Done(
      long sequence, Kind kind, String content, int status, Verdict verdict, Instant at) {}

  public record Work(
      UUID accountId,
      UUID subscriptionId,
      Session session,
      Notice abortReason,
      int opened,
      List<Ended> ended,
      List<Reserved> reserved,
      List<Movement> movements,
      List<Match> matches,
      List<Place> containers,
      List<Charge> charges,
      List<Unfunded> unfunded,
      List<Crossing> crossings,
      Done operation,
      Identity identity) {}
}
