package dev.chargeline.charging.application;

import dev.chargeline.charging.domain.Line.Item;
import dev.chargeline.charging.domain.RecordTurn;
import dev.chargeline.charging.domain.SessionOutcome.Work;
import dev.chargeline.charging.domain.SessionScene;
import dev.chargeline.charging.domain.SessionScene.Use;
import dev.chargeline.charging.domain.UsageRecord;
import dev.chargeline.platform.core.Uuid7;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class Records {

  private final SessionTable table;
  private final Periods periods;
  private final Plans plans;
  private final UsageBook book;
  private final Clock clock;

  Records(SessionTable table, Periods periods, Plans plans, UsageBook book, Clock clock) {
    this.table = table;
    this.periods = periods;
    this.plans = plans;
    this.book = book;
    this.clock = clock;
  }

  public Work book(UsageRecord record) {
    Instant now = clock.instant();
    SessionScene scene =
        periods
            .upToDate(
                () -> table.scene(record, now),
                List.of(new Use(record.ratingGroup(), record.end())),
                now)
            .orElseThrow(
                () -> new IllegalStateException("line " + record.line() + " is not known here"));
    Work work =
        RecordTurn.of(
            scene,
            record,
            plans.among(scene.line().items().stream().map(Item::offeringVersionId).toList()),
            now,
            () -> Uuid7.at(now));
    book.write(scene, work);
    return work;
  }
}
