package dev.chargeline.charging.application;

import dev.chargeline.charging.domain.Charge;
import dev.chargeline.charging.domain.ChargingRefused;
import dev.chargeline.charging.domain.ChargingRefused.Reason;
import dev.chargeline.charging.domain.Plan;
import dev.chargeline.charging.domain.RerateJob;
import dev.chargeline.charging.domain.RerateJob.State;
import dev.chargeline.charging.domain.Rerating;
import dev.chargeline.charging.domain.Rerating.Affected;
import dev.chargeline.charging.domain.Rerating.Sums;
import dev.chargeline.charging.domain.SessionScene;
import dev.chargeline.charging.domain.SessionScene.Use;
import dev.chargeline.platform.core.Uuid7;
import dev.chargeline.platform.messaging.Audit;
import dev.chargeline.platform.messaging.Change;
import dev.chargeline.platform.messaging.JobQueue;
import dev.chargeline.platform.messaging.Message;
import dev.chargeline.platform.messaging.Outbox;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class Reratings {

  public static final JobQueue QUEUE =
      new JobQueue("charging.rerating", Duration.ofSeconds(5), Duration.ofMinutes(5), 50);

  public record Job(UUID jobId) {}

  public record Wish(
      List<UUID> accounts,
      UUID version,
      UUID newVersion,
      LocalDate from,
      LocalDate to,
      String reason,
      boolean dryRun) {}

  private record Place(UUID account, UUID match) {}

  private record Step(List<UUID> matches, UUID nextAccount) {}

  private record Moved(Place next, Sums sums) {}

  private static final int MOST_ACCOUNTS = 100;
  private static final int TRIES_FOR_A_BUSY_ACCOUNT = 20;
  private static final Duration BETWEEN_TRIES = Duration.ofMillis(200);

  private final SessionTable table;
  private final BalanceBook book;
  private final Periods periods;
  private final Plans plans;
  private final UsageBook usage;
  private final BalanceScreen screen;
  private final JdbcClient database;
  private final TransactionTemplate transaction;
  private final Outbox outbox;
  private final Audit audit;
  private final Clock clock;

  Reratings(
      SessionTable table,
      BalanceBook book,
      Periods periods,
      Plans plans,
      UsageBook usage,
      BalanceScreen screen,
      JdbcClient database,
      TransactionTemplate transaction,
      Outbox outbox,
      Audit audit,
      Clock clock) {
    this.table = table;
    this.book = book;
    this.periods = periods;
    this.plans = plans;
    this.usage = usage;
    this.screen = screen;
    this.database = database;
    this.transaction = transaction;
    this.outbox = outbox;
    this.audit = audit;
    this.clock = clock;
  }

  public RerateJob plan(Wish wish, String person) {
    String reason = Corrections.reason(wish.reason());
    boolean hasAccounts = wish.accounts() != null && !wish.accounts().isEmpty();
    if (hasAccounts == (wish.version() != null)
        || (hasAccounts && wish.accounts().size() > MOST_ACCOUNTS)) {
      throw new ChargingRefused(Reason.RERATING_SCOPE);
    }
    return transaction.execute(status -> planned(wish, hasAccounts, reason, person));
  }

  private RerateJob planned(Wish wish, boolean hasAccounts, String reason, String person) {
    List<UUID> versions =
        hasAccounts ? List.of(wish.newVersion()) : List.of(wish.newVersion(), wish.version());
    if (versions.stream().map(plans.among(versions)).anyMatch(Optional::isEmpty)) {
      throw new ChargingRefused(Reason.OFFER_UNKNOWN);
    }
    UUID[] accounts = hasAccounts ? wish.accounts().stream().distinct().toArray(UUID[]::new) : null;
    if (hasAccounts && known(accounts) < accounts.length) {
      throw new ChargingRefused(Reason.ACCOUNT_UNKNOWN);
    }
    Instant now = clock.instant();
    UUID id = Uuid7.at(now);
    int made =
        database
            .sql(
                """
                insert into rerating_job (id, tenant_id, account_ids, offering_version_id,
                  new_offering_version_id, from_at, to_at, reason, dry_run, state, requested_by,
                  requested_at)
                select :id, t.id, cast(:accounts as uuid[]), cast(:version as uuid), :newVersion, d.first, d.past, :reason,
                       :dryRun, 'PLANNED', :person, cast(:now as timestamptz)
                  from tenant t
                 cross join lateral (
                       select cast(:from as date)::timestamp at time zone t.zone as first,
                              (cast(:to as date) + 1)::timestamp at time zone t.zone as past) d
                 where t.id = current_setting('app.tenant_id')::uuid
                   and d.first >= cast(:now as timestamptz) - interval '91 days'
                """)
            .param("id", id)
            .param("accounts", accounts)
            .param("version", wish.version())
            .param("newVersion", wish.newVersion())
            .param("reason", reason)
            .param("dryRun", wish.dryRun())
            .param("person", person)
            .param("now", now.toString())
            .param("from", wish.from())
            .param("to", wish.to())
            .update();
    if (made == 0) {
      throw new ChargingRefused(Reason.RERATING_DAYS);
    }
    requireNoOpenSession(id);
    RerateJob job = one(id);
    audit.record(
        Change.of("rerating.plan", "rerating-job", id.toString()).to(facts(job)).because(reason));
    ask(id);
    return job;
  }

  private int known(UUID[] accounts) {
    return database
        .sql("select count(*) from charging_account where id = any(?)")
        .param(accounts)
        .query(Integer.class)
        .single();
  }

  public RerateJob approve(UUID id, String person) {
    return transaction.execute(
        status -> {
          RerateJob before = locked(id);
          Instant now = clock.instant();
          before.mayBeApprovedBy(person, now);
          requireNoOpenSession(id);
          database
              .sql(
                  """
                  update rerating_job set state = 'APPROVED', approved_by = ?, approved_at = ?
                   where id = ?
                  """)
              .params(person, Timestamp.from(now), id)
              .update();
          RerateJob after = one(id);
          audit.record(
              Change.of("rerating.approve", "rerating-job", id.toString())
                  .from(facts(before))
                  .to(facts(after))
                  .because(after.reason()));
          ask(id);
          return after;
        });
  }

  public RerateJob job(UUID id) {
    return transaction.execute(status -> one(id));
  }

  public List<RerateJob> page(UUID before, int size) {
    return transaction.execute(
        status ->
            database
                .sql(
                    """
                    select rerating_row(j)::text
                      from rerating_job j
                     where cast(:before as uuid) is null or j.id < :before
                     order by j.id desc
                     limit :size
                    """)
                .param("before", before)
                .param("size", size)
                .query(String.class)
                .list()
                .stream()
                .map(Reratings::read)
                .toList());
  }

  public void work(UUID id) {
    try {
      RerateJob job = transaction.execute(status -> one(id));
      if (job.state() == State.PLANNED) {
        compare(job);
      } else if (job.isToBeRun()) {
        run(job);
      }
    } catch (ChargingRefused refused) {
      transaction.executeWithoutResult(
          status ->
              database
                  .sql(
                      """
                      update rerating_job set state = 'FAILED', failure = ?, finished_at = ?
                       where id = ? and state in ('PLANNED', 'APPROVED', 'RUNNING')
                      """)
                  .params(refused.reason().name(), Timestamp.from(clock.instant()), id)
                  .update());
    }
  }

  private void compare(RerateJob job) {
    Sums sums = Sums.NONE;
    Place place = new Place(null, null);
    Rerating rerating = null;
    while (place != null) {
      Place here = place;
      if (here.match() == null) {
        rerating = rerating(job);
      }
      Rerating carried = rerating;
      Moved moved =
          patiently(
              status -> {
                status.setRollbackOnly();
                return move(job, here, carried, turns -> {});
              });
      sums = sums.plus(moved.sums());
      place = moved.next();
    }
    Sums all = sums;
    transaction.executeWithoutResult(
        status ->
            database
                .sql(
                    """
                    update rerating_job
                       set state = 'COMPARED', charge_count = ?, old_sum = ?, new_sum = ?,
                           unfunded_units = ?
                     where id = ? and state = 'PLANNED'
                    """)
                .params(all.charges(), all.before(), all.after(), all.unfunded(), job.id())
                .update());
  }

  private void run(RerateJob job) {
    boolean goesOn = true;
    while (goesOn) {
      goesOn = patiently(status -> step(job.id()));
    }
  }

  private boolean step(UUID id) {
    RerateJob job = locked(id);
    if (!job.isToBeRun()) {
      return false;
    }
    Moved moved =
        move(job, new Place(job.lastAccountId(), job.lastMatchId()), rerating(job), usage::rerate);
    boolean isDone = moved.next() == null;
    database
        .sql(
            """
            update rerating_job
               set state = :state, last_account_id = coalesce(:account, last_account_id),
                   last_match_id = :match, done_count = done_count + :charges,
                   done_old_sum = done_old_sum + :before, done_new_sum = done_new_sum + :after,
                   finished_at = :finished
             where id = :id
            """)
        .param("state", (isDone ? State.DONE : State.RUNNING).name())
        .param("account", isDone ? null : moved.next().account())
        .param("match", isDone ? null : moved.next().match())
        .param("charges", moved.sums().charges())
        .param("before", moved.sums().before())
        .param("after", moved.sums().after())
        .param("finished", isDone ? Timestamp.from(clock.instant()) : null)
        .param("id", id)
        .update();
    return !isDone;
  }

  private Moved move(
      RerateJob job, Place place, Rerating rerating, Consumer<List<Rerating.Turn>> write) {
    Step step = next(job.id(), place);
    if (step.matches().isEmpty()) {
      return new Moved(
          step.nextAccount() == null ? null : new Place(step.nextAccount(), null), Sums.NONE);
    }
    List<Rerating.Turn> turns = turns(place.account(), step.matches(), rerating);
    if (!turns.isEmpty()) {
      write.accept(turns);
      screen.forgetAfterwards(place.account());
    }
    return new Moved(
        new Place(place.account(), step.matches().getLast()),
        turns.stream().map(Rerating.Turn::sums).reduce(Sums.NONE, Sums::plus));
  }

  private List<Rerating.Turn> turns(UUID account, List<UUID> matches, Rerating rerating) {
    book.lockAtOnce(account).orElseThrow();
    Instant now = clock.instant();
    List<Affected> rows =
        table.affected(matches).stream().filter(row -> !row.charges().isEmpty()).toList();
    if (rows.isEmpty()) {
      return List.of();
    }
    List<SessionScene> scenes =
        periods.allUpToDate(
            () -> table.scenesOf(rows, now),
            rows.stream()
                .map(
                    row ->
                        row.charges().stream()
                            .map(charge -> new Use(charge.ratingGroup(), charge.eventEnd()))
                            .toList())
                .toList(),
            now);
    rerating.knowing(
        plans.of(
            rows.stream()
                .flatMap(row -> row.charges().stream())
                .map(Charge::offeringVersionId)
                .distinct()
                .toList()));
    List<Rerating.Turn> turns = new ArrayList<>();
    for (int number = 0; number < rows.size(); number++) {
      turns.add(rerating.turn(scenes.get(number), rows.get(number)));
    }
    return turns;
  }

  private Rerating rerating(RerateJob job) {
    Instant now = clock.instant();
    UUID named = job.newOfferingVersionId();
    Plan plan = transaction.execute(status -> plans.of(List.of(named)).apply(named));
    return new Rerating(job.offeringVersionId(), plan, job.reason(), now, () -> Uuid7.at(now));
  }

  private Step next(UUID job, Place place) {
    return Json.MAPPER.readValue(
        database
            .sql("select rerating_step(?, cast(? as uuid), cast(? as uuid))::text")
            .params(job, place.account(), place.match())
            .query(String.class)
            .single(),
        Step.class);
  }

  private <T> T patiently(Function<TransactionStatus, T> work) {
    for (int tries = 1; ; tries++) {
      try {
        return transaction.execute(work::apply);
      } catch (PessimisticLockingFailureException busy) {
        if (tries == TRIES_FOR_A_BUSY_ACCOUNT) {
          throw busy;
        }
        rest(busy);
      }
    }
  }

  private static void rest(PessimisticLockingFailureException busy) {
    try {
      Thread.sleep(BETWEEN_TRIES);
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
      throw busy;
    }
  }

  private void requireNoOpenSession(UUID id) {
    if (database
        .sql("select rerating_meets_open_session(?)")
        .param(id)
        .query(Boolean.class)
        .single()) {
      throw new ChargingRefused(Reason.SESSION_OPEN);
    }
  }

  private void ask(UUID id) {
    outbox.enqueue(QUEUE, List.of(new Message(id.toString(), "rerating.work", 1, new Job(id))));
  }

  private RerateJob locked(UUID id) {
    database
        .sql("select id from rerating_job where id = ? for update")
        .param(id)
        .query(UUID.class)
        .optional()
        .orElseThrow(() -> new ChargingRefused(Reason.RERATING_UNKNOWN));
    return one(id);
  }

  private RerateJob one(UUID id) {
    return database
        .sql("select rerating_row(j)::text from rerating_job j where j.id = ?")
        .param(id)
        .query(String.class)
        .optional()
        .map(Reratings::read)
        .orElseThrow(() -> new ChargingRefused(Reason.RERATING_UNKNOWN));
  }

  private static RerateJob read(String row) {
    return Json.MAPPER.readValue(row, RerateJob.class);
  }

  private static Map<String, Object> facts(RerateJob job) {
    Map<String, Object> facts = new HashMap<>();
    facts.put("accounts", job.accountIds());
    facts.put("offeringVersion", job.offeringVersionId());
    facts.put("newOfferingVersion", job.newOfferingVersionId());
    facts.put("from", job.from().toString());
    facts.put("to", job.to().toString());
    facts.put("dryRun", job.dryRun());
    facts.put("state", job.state().name());
    facts.put("oldSum", Objects.toString(job.oldSum(), null));
    facts.put("newSum", Objects.toString(job.newSum(), null));
    facts.put("requestedBy", job.requestedBy());
    facts.put("approvedBy", job.approvedBy());
    return facts;
  }
}
