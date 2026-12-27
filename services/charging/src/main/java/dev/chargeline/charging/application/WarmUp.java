package dev.chargeline.charging.application;

import dev.chargeline.charging.domain.SessionOutcome;
import dev.chargeline.charging.domain.UsageReport;
import dev.chargeline.charging.domain.UsageReport.Client;
import dev.chargeline.charging.domain.UsageReport.Container;
import dev.chargeline.charging.domain.UsageReport.Group;
import dev.chargeline.charging.domain.UsageReport.Kind;
import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.core.Uuid7;
import dev.chargeline.rating.RatingGroup;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@ConditionalOnBooleanProperty("chargeline.nchf.enabled")
class WarmUp implements ApplicationRunner {

  private static final Logger LOG = LoggerFactory.getLogger(WarmUp.class);
  private static final int AT_ONCE = 8;
  private static final int SESSIONS = 600;
  private static final long USED = 9L << 20;
  private static final String SUBSCRIBER = "imsi-000000000000000";
  private static final Client CLIENT = new Client("warm-up", true, null);

  private final Sessions sessions;
  private final JdbcClient database;
  private final TransactionTemplate transaction;
  private final Clock clock;
  private final Duration longest;

  WarmUp(
      Sessions sessions,
      JdbcClient database,
      TransactionTemplate transaction,
      Clock clock,
      @Value("${chargeline.charging.warm-up}") Duration longest) {
    this.sessions = sessions;
    this.database = database;
    this.transaction = transaction;
    this.clock = clock;
    this.longest = longest;
  }

  @Override
  public void run(ApplicationArguments arguments) {
    if (longest.isPositive()) {
      long start = System.nanoTime();
      int played = play(SESSIONS);
      LOG.info(
          "ready after {} practice sessions in {} ms",
          played,
          Duration.ofNanos(System.nanoTime() - start).toMillis());
    }
  }

  int play(int wanted) {
    long end = System.nanoTime() + longest.toNanos();
    int each = Math.ceilDiv(wanted, AT_ONCE);
    Callable<Integer> player =
        () -> {
          UUID nobody = UUID.randomUUID();
          int played = 0;
          while (played < each && System.nanoTime() < end) {
            TenantContext.call(nobody, this::session);
            played++;
          }
          return played;
        };
    try (ExecutorService players = Executors.newVirtualThreadPerTaskExecutor()) {
      int played = 0;
      for (Future<Integer> one :
          players.invokeAll(IntStream.range(0, AT_ONCE).mapToObj(number -> player).toList())) {
        played += one.get();
      }
      return played;
    } catch (ExecutionException failed) {
      LOG.warn("the practice sessions stopped, the first calls may be slow", failed);
      return 0;
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
      return 0;
    }
  }

  private Boolean session() {
    return transaction.execute(
        status -> {
          status.setRollbackOnly();
          Instant now = clock.instant();
          aLineWithDataAndMoney(now);
          UUID session = worked(report(Kind.CREATE, null, 1, now), now).verdict().session();
          worked(report(Kind.UPDATE, session, 2, now), now);
          worked(report(Kind.UPDATE, session, 3, now), now);
          return worked(report(Kind.RELEASE, session, 4, now), now).work() != null;
        });
  }

  private SessionOutcome worked(UsageReport report, Instant now) {
    return sessions.worked(report, report.identity().orElse(null), now);
  }

  private static UsageReport report(Kind kind, UUID session, long sequence, Instant now) {
    boolean isFirst = kind == Kind.CREATE;
    return new UsageReport(
        kind,
        session,
        CLIENT,
        SUBSCRIBER,
        sequence,
        now,
        false,
        "1",
        null,
        List.of(
            new Group(
                RatingGroup.HOME_DATA.code(),
                kind != Kind.RELEASE,
                null,
                isFirst ? List.of() : List.of(new Container(sequence, USED, now, false)))),
        Set.of());
  }

  private void aLineWithDataAndMoney(Instant now) {
    database
        .sql(
            """
            with facts as (
              select cast(:tenant as uuid) as tenant, cast(:account as uuid) as account,
                     cast(:line as uuid) as line, cast(:offer as uuid) as offer,
                     cast(:now as timestamptz) as now_is
            ), offered as (
              insert into price_plan_snapshot (offering_version_id, tenant_id, content)
              select offer, tenant, jsonb_build_object(
                       'versionId', offer, 'code', 'WARM-UP', 'name', 'Warm-up', 'allowances', '[]'::jsonb,
                       'prices', jsonb_build_array(jsonb_build_object(
                         'kind', 'USAGE', 'ratingGroup', 10, 'unit', 'BYTE', 'net', '0.001',
                         'gross', '0.0012', 'stepUnits', 102400, 'minimumUnits', 0,
                         'taxCategory', 'DEMO-STD', 'taxRate', '0.20')))
                from facts
            ), capped as (
              insert into cap_policy (tenant_id, code, rating_groups, default_amount, warn_ratio,
                extra_notice_amount)
              select tenant, 'WARM-UP', '{20}', 50, 0.8, 100 from facts
            ), opened as (
              insert into charging_account (id, tenant_id, customer_id, kind, currency, zone,
                cycle_day, status, source_version)
              select account, tenant, account, 'PREPAID', 'EUR', 'UTC', 1, 'OPEN', 1 from facts
            ), served as (
              insert into charged_subscription (id, tenant_id, account_id, supi, msisdn, state,
                suspended, restriction, items, source_version)
              select line, tenant, account, :subscriber, '+0', 'ACTIVE', false, 'NONE',
                     jsonb_build_array(jsonb_build_object('itemId', line, 'role', 'MAIN',
                       'from', now_is - interval '1 day', 'offeringVersionId', offer)), 1
                from facts
            )
            insert into bucket (id, tenant_id, account_id, subscription_id, role, kind, unit,
              rating_groups, granted, priority, valid_from, valid_to, source, source_ref)
            select given.id, tenant, account, given.line, 'FUNDING', given.kind, given.unit, '{10}',
                   given.amount, given.priority, now_is - interval '1 day', now_is + interval '1 day',
                   given.source, given.id::text
              from facts
             cross join lateral (values
               (gen_random_uuid(), null::uuid, 'WALLET', 'MONEY', 20, 100, 'ACCOUNT'),
               (gen_random_uuid(), line, 'ALLOWANCE', 'BYTE', 26214400, 20, 'PERIOD'))
               as given (id, line, kind, unit, amount, priority, source)
            """)
        .param("tenant", TenantContext.require())
        .param("account", Uuid7.at(now))
        .param("line", Uuid7.at(now))
        .param("offer", TenantContext.require())
        .param("subscriber", SUBSCRIBER)
        .param("now", now.toString())
        .update();
  }
}
