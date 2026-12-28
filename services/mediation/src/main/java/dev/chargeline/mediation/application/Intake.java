package dev.chargeline.mediation.application;

import dev.chargeline.mediation.domain.Suspicion;
import dev.chargeline.mediation.domain.UsageFact;
import dev.chargeline.platform.messaging.EventTopic;
import dev.chargeline.platform.messaging.Message;
import dev.chargeline.platform.messaging.Outbox;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Component
public class Intake {

  public static final EventTopic TOPIC = EventTopic.kept("mediation.usage.v1", Duration.ofDays(14));

  public enum Result {
    ACCEPTED,
    DUPLICATE,
    SUSPENDED
  }

  record Outcome(
      Entry entry, UsageFact fact, Result result, Suspicion reason, Owner owner, Marks marks) {}

  record Marks(String key, String content) {}

  record Owner(UUID subscriptionId, UUID accountId) {}

  record Known(int no, boolean isKnown, UUID subscriptionId, UUID accountId, String contentHash) {}

  record Place(UUID source, String recordId, int part) {}

  private record NormalizedUsage(
      UUID accountId,
      UUID subscriptionId,
      String usageKey,
      String source,
      UUID fileId,
      String recordId,
      int part,
      boolean isFinal,
      int ratingGroup,
      Instant startAt,
      Instant endAt,
      LocalDate eventDay,
      long units,
      Long uplink,
      Long downlink,
      String chargingId,
      String servingNetwork,
      boolean overlapsLive,
      Instant receivedAt) {}

  private static final String NORMALIZED = "usage.normalized";
  private static final HexFormat HEX = HexFormat.of();

  private final UsageTable table;
  private final Outbox outbox;
  private final MeterRegistry metrics;
  private final Clock clock;

  Intake(UsageTable table, Outbox outbox, MeterRegistry metrics, Clock clock) {
    this.table = table;
    this.outbox = outbox;
    this.metrics = metrics;
    this.clock = clock;
  }

  List<Outcome> take(List<Entry> entries) {
    Instant now = clock.instant();
    List<Outcome> outcomes = judged(entries, now);
    List<Outcome> accepted =
        outcomes.stream().filter(outcome -> outcome.result() == Result.ACCEPTED).toList();
    if (!accepted.isEmpty()) {
      table.insertRecords(accepted);
      outbox.publish(TOPIC, accepted.stream().map(Intake::message).toList());
    }
    table.keepInSuspense(outcomes, now);
    table.addCounts(changes(outcomes));
    TransactionSynchronizationManager.registerSynchronization(new Counting(outcomes));
    return outcomes;
  }

  private final class Counting implements TransactionSynchronization {

    private final List<Outcome> outcomes;

    Counting(List<Outcome> outcomes) {
      this.outcomes = outcomes;
    }

    @Override
    public void afterCommit() {
      for (Result result : Result.values()) {
        metrics
            .counter("cl.med.records", "result", result.name())
            .increment(
                outcomes.stream()
                    .filter(outcome -> outcome.result() == result)
                    .filter(Intake::isNews)
                    .count());
      }
    }
  }

  static boolean isNews(Outcome outcome) {
    return outcome.entry().suspenseId() == null || outcome.result() != Result.SUSPENDED;
  }

  private List<Outcome> judged(List<Entry> entries, Instant now) {
    List<UsageFact> facts =
        entries.stream()
            .map(entry -> UsageFact.of(entry.usage(), entry.source().overlapsLive()).orElse(null))
            .toList();
    List<Known> known = table.known(entries, facts);
    Map<Place, String> taken = new HashMap<>();
    List<Outcome> outcomes = new ArrayList<>(entries.size());
    for (int no = 0; no < entries.size(); no++) {
      outcomes.add(judged(entries.get(no), facts.get(no), known.get(no), taken, now));
    }
    return outcomes;
  }

  private static Outcome judged(
      Entry entry, UsageFact fact, Known known, Map<Place, String> taken, Instant now) {
    if (fact == null) {
      return suspended(entry, null, Suspicion.BAD_VALUE);
    }
    Place place = new Place(entry.source().id(), fact.recordId(), fact.part());
    String content = HEX.formatHex(UsageFact.contentHash(entry.raw()));
    String before = taken.getOrDefault(place, known.contentHash());
    if (before != null) {
      return before.equals(content)
          ? new Outcome(entry, fact, Result.DUPLICATE, null, null, null)
          : suspended(entry, fact, Suspicion.CONFLICT);
    }
    var suspicion = fact.suspicion(entry.receivedAt(), now);
    if (suspicion.isPresent()) {
      return suspended(entry, fact, suspicion.get());
    }
    if (known.accountId() == null) {
      return suspended(
          entry, fact, known.isKnown() ? Suspicion.NO_OWNER_AT_TIME : Suspicion.UNKNOWN_IDENTIFIER);
    }
    taken.put(place, content);
    return new Outcome(
        entry,
        fact,
        Result.ACCEPTED,
        null,
        new Owner(known.subscriptionId(), known.accountId()),
        new Marks(HEX.formatHex(fact.key(entry.source().code())), content));
  }

  private static Outcome suspended(Entry entry, UsageFact fact, Suspicion reason) {
    return new Outcome(entry, fact, Result.SUSPENDED, reason, null, null);
  }

  static LocalDate countedDay(Outcome outcome) {
    if (outcome.fact() != null) {
      return outcome.fact().day();
    }
    return LocalDate.ofInstant(outcome.entry().receivedAt(), ZoneOffset.UTC);
  }

  private static Counts changes(List<Outcome> outcomes) {
    Counts counts = new Counts();
    for (Outcome outcome : outcomes) {
      Entry entry = outcome.entry();
      if (isNews(outcome)) {
        if (entry.suspenseId() != null) {
          counts.add(entry.source().id(), entry.fileId(), entry.countedDay(), Result.SUSPENDED, -1);
        }
        counts.add(entry.source().id(), entry.fileId(), countedDay(outcome), outcome.result(), 1);
      }
    }
    return counts;
  }

  private static Message message(Outcome outcome) {
    Entry entry = outcome.entry();
    UsageFact fact = outcome.fact();
    return new Message(
        outcome.owner().accountId().toString(),
        NORMALIZED,
        1,
        new NormalizedUsage(
            outcome.owner().accountId(),
            outcome.owner().subscriptionId(),
            outcome.marks().key(),
            entry.source().code(),
            entry.fileId(),
            fact.recordId(),
            fact.part(),
            fact.isFinal(),
            fact.ratingGroup(),
            fact.start(),
            fact.end(),
            fact.day(),
            fact.units(),
            fact.uplink(),
            fact.downlink(),
            fact.chargingId(),
            fact.network(),
            entry.source().overlapsLive(),
            entry.receivedAt()));
  }
}
