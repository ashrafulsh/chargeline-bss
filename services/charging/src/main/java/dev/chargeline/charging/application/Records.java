package dev.chargeline.charging.application;

import dev.chargeline.charging.domain.Line.Item;
import dev.chargeline.charging.domain.Match;
import dev.chargeline.charging.domain.MatchRows;
import dev.chargeline.charging.domain.Plan;
import dev.chargeline.charging.domain.RecordTurn;
import dev.chargeline.charging.domain.RecordTurn.Turn;
import dev.chargeline.charging.domain.SessionScene;
import dev.chargeline.charging.domain.SessionScene.Use;
import dev.chargeline.charging.domain.UsageRecord;
import dev.chargeline.platform.core.Uuid7;
import dev.chargeline.rating.RatingGroup;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import org.springframework.stereotype.Component;

@Component
public class Records {

  public record Fact(
      UUID subscriptionId,
      String usageKey,
      String source,
      String recordId,
      boolean isFinal,
      int ratingGroup,
      Instant startAt,
      Instant endAt,
      long units,
      String chargingId,
      boolean overlapsLive,
      Instant receivedAt) {

    UsageRecord record() {
      return new UsageRecord(
          usageKey,
          subscriptionId,
          overlapsLive ? chargingId : ownSession(),
          ratingGroup == RatingGroup.SMS.code() ? Match.Kind.EVENT : Match.Kind.SESSION,
          ratingGroup,
          units,
          startAt,
          endAt,
          isFinal);
    }

    private String ownSession() {
      byte[] name = (source + "\n" + recordId).getBytes(StandardCharsets.UTF_8);
      return MatchRows.ofOneRecord(UUID.nameUUIDFromBytes(name));
    }
  }

  private final SessionTable table;
  private final Periods periods;
  private final Plans plans;
  private final UsageBook book;
  private final Clock clock;

  private final Timer rating;
  private final Timer freshness;

  Records(
      SessionTable table,
      Periods periods,
      Plans plans,
      UsageBook book,
      Clock clock,
      MeterRegistry metrics) {
    this.table = table;
    this.periods = periods;
    this.plans = plans;
    this.book = book;
    this.clock = clock;
    this.rating =
        Timer.builder("cl.record.rating")
            .publishPercentileHistogram()
            .maximumExpectedValue(Duration.ofSeconds(5))
            .register(metrics);
    this.freshness =
        Timer.builder("cl.usage.freshness")
            .serviceLevelObjectives(
                Duration.ofSeconds(5),
                Duration.ofMinutes(1),
                Duration.ofMinutes(5),
                Duration.ofMinutes(10),
                Duration.ofHours(1),
                Duration.ofHours(6))
            .register(metrics);
  }

  public void take(List<Fact> facts) {
    rating.record(() -> book(facts.stream().map(Fact::record).toList()));
    UsageBook.afterCommit(
        () -> {
          Instant now = clock.instant();
          facts.forEach(fact -> freshness.record(Duration.between(fact.receivedAt(), now)));
        });
  }

  public List<Turn> book(List<UsageRecord> records) {
    Instant now = clock.instant();
    AtomicReference<Set<String>> known = new AtomicReference<>();
    List<SessionScene> scenes =
        periods.allUpToDate(
            () -> {
              SessionTable.Scenes found = table.scenes(records, now);
              known.set(found.booked());
              return found.scenes();
            },
            records.stream()
                .map(record -> List.of(new Use(record.ratingGroup(), record.end())))
                .toList(),
            now);
    Set<String> booked = new HashSet<>(known.get());
    RecordTurn turn = new RecordTurn(offers(scenes), now, () -> Uuid7.at(now));
    List<Turn> turns = new ArrayList<>();
    for (int number = 0; number < records.size(); number++) {
      if (booked.add(records.get(number).key())) {
        turns.add(turn.book(scenes.get(number), records.get(number)));
      }
    }
    if (!turns.isEmpty()) {
      book.write(turns);
    }
    return turns;
  }

  private Function<UUID, Optional<Plan>> offers(List<SessionScene> scenes) {
    List<UUID> versions =
        scenes.stream()
            .flatMap(scene -> scene.line().items().stream())
            .map(Item::offeringVersionId)
            .distinct()
            .toList();
    Function<UUID, Plan> known = plans.of(versions);
    versions.forEach(known::apply);
    return version -> Optional.of(known.apply(version));
  }
}
