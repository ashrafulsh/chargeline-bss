package dev.chargeline.charging.domain;

import dev.chargeline.charging.domain.Line.Item;
import dev.chargeline.charging.domain.UsageReport.Anomaly;
import dev.chargeline.charging.domain.UsageReport.Kind;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public record SessionScene(
    Account account,
    int openSessions,
    ServedLine line,
    Session session,
    Operation operation,
    List<Bucket> buckets,
    List<Held> held,
    Set<Place> known,
    List<Match> matches) {

  public enum State {
    OPEN,
    RELEASED,
    EXPIRED,
    ABORTED
  }

  public record ServedLine(
      UUID id, boolean named, boolean ended, boolean barred, List<Item> items) {}

  public record Session(
      UUID id,
      String clientId,
      String chargingId,
      State state,
      long lastSequence,
      String notifyUri,
      Set<Anomaly> anomalies,
      Instant knownSince,
      Instant openedAt,
      Instant lastRequestAt,
      Instant expiresAt,
      Instant closedAt) {

    boolean isOpen() {
      return state == State.OPEN;
    }

    Session noted(Set<Anomaly> all) {
      return new Session(
          id,
          clientId,
          chargingId,
          state,
          lastSequence,
          notifyUri,
          all,
          knownSince,
          openedAt,
          lastRequestAt,
          expiresAt,
          closedAt);
    }
  }

  public record Operation(Kind kind, String content, Verdict verdict) {}

  public record Held(UUID id, int ratingGroup, UUID bucketId, BigDecimal amount) {}

  public record Place(int ratingGroup, long sequence) {}

  public record Match(
      UUID id,
      int ratingGroup,
      String chargingId,
      Instant openedAt,
      boolean filesExpected,
      Instant fromAt,
      Instant toAt,
      Instant endedAt,
      long onlineUnits,
      long recordUnits,
      long bookedUnits,
      Map<UUID, Long> counters) {}
}
