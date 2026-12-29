package dev.chargeline.charging.domain;

import dev.chargeline.charging.domain.Line.Item;
import dev.chargeline.charging.domain.UsageReport.Anomaly;
import dev.chargeline.charging.domain.UsageReport.Kind;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Stream;

public record SessionScene(
    Account account,
    int openSessions,
    ServedLine line,
    Session session,
    Operation operation,
    List<Bucket> buckets,
    List<CapPolicy> policies,
    List<Held> held,
    Set<Place> known,
    List<Match> matches,
    List<Match> candidates,
    List<Earlier> earlier,
    boolean chargingIdUsed) {

  boolean isCapped(int ratingGroup, Instant at) {
    return without(ratingGroup, at).findAny().isEmpty();
  }

  SessionScene with(List<Bucket> nowInBuckets, List<Match> nowInRows) {
    return new SessionScene(
        account,
        openSessions,
        line,
        session,
        operation,
        nowInBuckets,
        policies,
        held,
        known,
        matches,
        nowInRows,
        earlier,
        chargingIdUsed);
  }

  public List<Bucket> missingCaps(List<Use> uses, Instant now, Supplier<UUID> ids) {
    Map<String, Bucket> missing = new LinkedHashMap<>();
    for (Use use : uses) {
      Instant at = use.at().isAfter(now) ? now : use.at();
      Cycle.Running period = account.cycle().at(at);
      without(use.ratingGroup(), at)
          .map(policy -> Bucket.cap(ids.get(), account, period, policy))
          .forEach(cap -> missing.putIfAbsent(cap.sourceRef(), cap));
    }
    return List.copyOf(missing.values());
  }

  private Stream<CapPolicy> without(int ratingGroup, Instant at) {
    return policies.stream()
        .filter(policy -> policy.ratingGroups().contains(ratingGroup))
        .filter(
            policy ->
                buckets.stream()
                    .filter(bucket -> policy.code().equals(bucket.capCode()))
                    .noneMatch(bucket -> bucket.covers(at)));
  }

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

  public record Use(int ratingGroup, Instant at) {}

  public record Operation(Kind kind, String content, Verdict verdict) {}

  public record Held(UUID id, int ratingGroup, UUID bucketId, BigDecimal amount) {}

  public record Place(int ratingGroup, long sequence) {}

  public record Earlier(
      boolean untouched,
      Instant sentAt,
      String proof,
      boolean repeated,
      Instant openedAt,
      Verdict verdict) {}
}
