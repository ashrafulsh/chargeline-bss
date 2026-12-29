package dev.chargeline.charging.application;

import dev.chargeline.charging.domain.Cutoff;
import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.messaging.Message;
import dev.chargeline.platform.messaging.Outbox;
import dev.chargeline.platform.web.Rounds;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class Markers {

  private record Place(ZoneId zone, int holdHours, LocalDate last, OffsetDateTime waitingSince) {}

  private record Open(String transaction, Integer backend) {}

  private static final Logger LOG = LoggerFactory.getLogger(Markers.class);
  private static final Duration LONG = Duration.ofMinutes(15);

  private final Rounds rounds;
  private final JdbcClient database;
  private final TransactionTemplate transaction;
  private final Outbox outbox;
  private final Clock clock;
  private final AtomicLong wait;

  Markers(
      Rounds rounds,
      JdbcClient database,
      TransactionTemplate transaction,
      Outbox outbox,
      Clock clock,
      MeterRegistry metrics) {
    this.rounds = rounds;
    this.database = database;
    this.transaction = transaction;
    this.outbox = outbox;
    this.clock = clock;
    this.wait = metrics.gauge("cl.marker.wait.seconds", new AtomicLong());
  }

  public void work() {
    AtomicLong longest = new AtomicLong();
    rounds.<LocalDate>work(
        "cut-off markers",
        last -> {
          longest.accumulateAndGet(waiting().toSeconds(), Math::max);
          workForOne();
          return null;
        });
    wait.set(longest.get());
    if (longest.get() > LONG.toSeconds()) {
      Open oldest = oldestTransaction();
      LOG.warn(
          "A cut-off marker waits for {} seconds. The oldest open transaction is {} of backend {}",
          longest.get(),
          oldest.transaction(),
          oldest.backend());
    }
  }

  public void workForOne() {
    Instant now = clock.instant();
    Place place = transaction.execute(status -> place());
    LocalDate newest = newest(place, now);
    for (LocalDate date = next(place, now); !date.isAfter(newest); date = date.plusDays(1)) {
      List<Cutoff> cuts = Cutoff.on(date, place.zone(), place.holdHours());
      transaction.executeWithoutResult(status -> write(cuts, now));
    }
  }

  public Duration waiting() {
    Instant now = clock.instant();
    Place place = transaction.execute(status -> place());
    Instant due = next(place, now).atStartOfDay(place.zone()).toInstant().plus(holdOf(place));
    Instant since =
        place.waitingSince() == null || due.isBefore(place.waitingSince().toInstant())
            ? due
            : place.waitingSince().toInstant();
    return since.isAfter(now) ? Duration.ZERO : Duration.between(since, now);
  }

  private static LocalDate newest(Place place, Instant now) {
    return LocalDate.ofInstant(now.minus(holdOf(place)), place.zone());
  }

  private static LocalDate next(Place place, Instant now) {
    return place.last() == null ? newest(place, now) : place.last().plusDays(1);
  }

  private static Duration holdOf(Place place) {
    return Duration.ofHours(place.holdHours());
  }

  private Place place() {
    return database
        .sql(
            """
            select t.zone, t.usage_hold_hours as hold_hours,
                   (select max(m.period_end) from cutoff_marker m) as last,
                   (select min(m.cut_at + make_interval(hours => m.hold_hours))
                      from cutoff_marker m where m.sent_at is null) as waiting_since
              from tenant t
             where t.id = ?
            """)
        .param(TenantContext.require())
        .query(
            (row, number) ->
                new Place(
                    ZoneId.of(row.getString("zone")),
                    row.getInt("hold_hours"),
                    row.getObject("last", LocalDate.class),
                    row.getObject("waiting_since", OffsetDateTime.class)))
        .single();
  }

  private void write(List<Cutoff> cuts, Instant now) {
    Set<Integer> made =
        new HashSet<>(
            database
                .sql(
                    """
                    insert into cutoff_marker
                      (tenant_id, cycle_day, period_start, period_end, cut_at, hold_hours, written_at)
                    select current_setting('app.tenant_id')::uuid, c."cycleDay", c."periodStart",
                           c."periodEnd", c."cutAt", c."holdHours", cast(? as timestamptz)
                      from jsonb_to_recordset(cast(? as jsonb)) as c (
                        "cycleDay" smallint, "periodStart" date, "periodEnd" date,
                        "cutAt" timestamptz, "holdHours" smallint)
                     limit 31
                    on conflict do nothing
                    returning cycle_day
                    """)
                .param(now.toString())
                .param(Json.text(cuts))
                .query(Integer.class)
                .list());
    outbox.hold(
        Charges.TOPIC,
        cuts.stream()
            .filter(cut -> made.contains(cut.cycleDay()))
            .map(cut -> new Message(TenantContext.require().toString(), "cutoff.reached", 1, cut))
            .toList());
  }

  private Open oldestTransaction() {
    return database
        .sql(
            """
            select o.id::text as transaction,
                   (select l.pid from pg_locks l
                     where l.locktype = 'transactionid' and l.granted and l.mode = 'ExclusiveLock'
                       and l.transactionid = o.id::xid
                     limit 1) as backend
              from (select pg_snapshot_xmin(pg_current_snapshot()) as id) o
            """)
        .query(Open.class)
        .single();
  }
}
