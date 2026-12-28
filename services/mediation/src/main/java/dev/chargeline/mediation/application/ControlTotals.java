package dev.chargeline.mediation.application;

import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.messaging.EventTopic;
import dev.chargeline.platform.messaging.Message;
import dev.chargeline.platform.messaging.Outbox;
import dev.chargeline.platform.web.Rounds;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class ControlTotals {

  public static final EventTopic TOPIC =
      EventTopic.kept("platform.control-total.v1", Duration.ofDays(30));

  private record Dimension(String source) {}

  private record ControlTotal(
      String service,
      String measure,
      LocalDate day,
      Dimension dimension,
      long count,
      String units,
      Instant at) {}

  private record Day(UUID sourceId, LocalDate eventDay) {}

  private record Counted(
      String code,
      LocalDate day,
      long received,
      long duplicate,
      long rejected,
      long accepted,
      BigDecimal acceptedUnits,
      long suspended,
      BigDecimal suspendedUnits) {}

  private static final int AT_ONCE = 10;

  private final JdbcClient database;
  private final Outbox outbox;
  private final Rounds rounds;
  private final TransactionTemplate transaction;
  private final Clock clock;

  ControlTotals(
      JdbcClient database,
      Outbox outbox,
      Rounds rounds,
      TransactionTemplate transaction,
      Clock clock) {
    this.database = database;
    this.outbox = outbox;
    this.rounds = rounds;
    this.transaction = transaction;
    this.clock = clock;
  }

  public void work() {
    rounds.<Boolean>work(
        "control totals", more -> transaction.execute(status -> published() ? true : null));
  }

  private boolean published() {
    List<Day> changed =
        database
            .sql(
                """
                select source_id, event_day from usage_day
                 where is_changed
                 order by source_id, event_day
                 limit ?
                   for update
                """)
            .param(AT_ONCE)
            .query(Day.class)
            .list();
    if (changed.isEmpty()) {
      return false;
    }
    Instant now = clock.instant();
    String operator = TenantContext.require().toString();
    outbox.publish(
        TOPIC,
        database
            .sql(
                """
                with day as (
                  update usage_day d set is_changed = false
                    from jsonb_to_recordset(cast(? as jsonb)) as asked ("sourceId" uuid, "eventDay" date)
                   where d.source_id = asked."sourceId" and d.event_day = asked."eventDay"
                  returning d.source_id, d.event_day, d.received_count, d.duplicate_count, d.rejected_count)
                select s.code, day.event_day as day, day.received_count as received,
                       day.duplicate_count as duplicate, day.rejected_count as rejected,
                       taken.records as accepted, taken.units as accepted_units,
                       waiting.records as suspended, waiting.units as suspended_units
                  from day
                  join usage_source s on s.id = day.source_id
                  cross join lateral (
                    select count(*) as records, coalesce(sum(r.units), 0) as units
                      from usage_record r
                     where r.source_id = day.source_id and r.event_day = day.event_day) taken
                  cross join lateral (
                    select count(*) as records, coalesce(sum(w.units), 0) as units
                      from suspense_record w
                     where w.source_id = day.source_id and w.counted_day = day.event_day
                       and w.state <> 'REPROCESSED') waiting
                 order by s.code, day.event_day
                 limit ?
                """)
            .params(Json.text(changed), changed.size())
            .query(Counted.class)
            .list()
            .stream()
            .flatMap(day -> totals(day, now))
            .map(total -> new Message(operator, "control.total", 1, total))
            .toList());
    return true;
  }

  private static Stream<ControlTotal> totals(Counted day, Instant now) {
    return Stream.of(
        total("usage.received", day, day.received(), null, now),
        total("usage.accepted", day, day.accepted(), day.acceptedUnits(), now),
        total("usage.duplicate", day, day.duplicate(), null, now),
        total("usage.suspended", day, day.suspended(), day.suspendedUnits(), now),
        total("usage.rejected", day, day.rejected(), null, now));
  }

  private static ControlTotal total(
      String measure, Counted day, long count, BigDecimal units, Instant now) {
    return new ControlTotal(
        "mediation",
        measure,
        day.day(),
        new Dimension(day.code()),
        count,
        units == null ? null : units.toPlainString(),
        now);
  }
}
