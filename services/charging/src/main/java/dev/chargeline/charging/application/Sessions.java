package dev.chargeline.charging.application;

import dev.chargeline.charging.domain.Line.Item;
import dev.chargeline.charging.domain.SessionOutcome;
import dev.chargeline.charging.domain.SessionOutcome.Unfunded;
import dev.chargeline.charging.domain.SessionOutcome.Unpaid;
import dev.chargeline.charging.domain.SessionOutcome.Work;
import dev.chargeline.charging.domain.SessionScene;
import dev.chargeline.charging.domain.SessionTurn;
import dev.chargeline.charging.domain.UsageReport;
import dev.chargeline.charging.domain.UsageReport.Container;
import dev.chargeline.charging.domain.UsageReport.Group;
import dev.chargeline.charging.domain.UsageReport.Identity;
import dev.chargeline.charging.domain.UsageReport.Kind;
import dev.chargeline.charging.domain.Verdict;
import dev.chargeline.charging.domain.Verdict.Result;
import dev.chargeline.platform.core.Uuid7;
import dev.chargeline.platform.messaging.Outbox;
import dev.chargeline.platform.web.TenantKeys;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@ConditionalOnBooleanProperty("chargeline.nchf.enabled")
public class Sessions {

  private static final Duration OLDEST = Duration.ofDays(90);
  private static final Duration AHEAD = Duration.ofMinutes(5);

  private final SessionTable table;
  private final Periods periods;
  private final Plans plans;
  private final Outbox outbox;
  private final TenantKeys keys;
  private final TransactionTemplate transaction;
  private final AccountTurns turns;
  private final Clock clock;
  private final MeterRegistry metrics;

  Sessions(
      SessionTable table,
      Periods periods,
      Plans plans,
      Outbox outbox,
      TenantKeys keys,
      TransactionTemplate transaction,
      AccountTurns turns,
      Clock clock,
      MeterRegistry metrics) {
    this.table = table;
    this.periods = periods;
    this.plans = plans;
    this.outbox = outbox;
    this.keys = keys;
    this.transaction = transaction;
    this.turns = turns;
    this.clock = clock;
    this.metrics = metrics;
  }

  public Verdict take(UsageReport sent) {
    Instant now = clock.instant();
    if (sent.time().isBefore(now.minus(OLDEST))) {
      return Verdict.refused(Result.INCOMPLETE, now, sent.sequence());
    }
    UsageReport report = sent.within(now.minus(OLDEST), now.plus(AHEAD));
    Identity identity = sent.identity().orElse(null);
    SessionOutcome outcome =
        turns.inTurn(report, () -> transaction.execute(status -> worked(report, identity, now)));
    if (outcome.work() != null) {
      turns.learn(report, outcome.work().session().id(), outcome.work().accountId());
    }
    if (outcome.again()) {
      metrics.counter("cl.nchf.replay").increment();
    } else {
      outcome.verdict().groups().stream()
          .filter(group -> group.quota() != null)
          .forEach(
              group ->
                  metrics
                      .counter("cl.grants", "group", String.valueOf(group.ratingGroup()))
                      .increment());
    }
    outcome
        .anomalies()
        .forEach(kind -> metrics.counter("cl.nchf.anomaly", "kind", kind.name()).increment());
    return outcome.verdict();
  }

  SessionOutcome worked(UsageReport report, Identity identity, Instant now) {
    Optional<SessionScene> found = periods.upToDate(() -> table.scene(report, identity, now), now);
    if (found.isEmpty()) {
      return withoutALine(report, now);
    }
    SessionScene scene = found.get();
    SessionOutcome outcome =
        SessionTurn.of(
            scene,
            report,
            identity,
            plans.among(scene.line().items().stream().map(Item::offeringVersionId).toList()),
            now,
            () -> Uuid7.at(now));
    Work work = outcome.work();
    if (work != null) {
      table.write(
          work, outbox.prepared(Charges.TOPIC, Charges.messages(scene.account(), work.charges())));
    }
    return outcome;
  }

  private SessionOutcome withoutALine(UsageReport report, Instant now) {
    List<Unfunded> lost =
        report.groups().stream()
            .flatMap(
                group ->
                    group.used().stream()
                        .filter(used -> used.units() > 0)
                        .map(used -> lost(report, group, used, now)))
            .toList();
    if (!lost.isEmpty()) {
      table.keep(lost);
    }
    return new SessionOutcome(
        Verdict.refused(Result.LINE_UNKNOWN, now, report.sequence()), false, Set.of(), null);
  }

  private Unfunded lost(UsageReport report, Group group, Container used, Instant now) {
    String token =
        HexFormat.of()
            .formatHex(keys.token(report.subscriber() == null ? "" : report.subscriber()));
    String source =
        report.session() == null
            ? HexFormat.of()
                .formatHex(
                    keys.token(
                        String.join(
                            "\n",
                            report.client().id(),
                            report.subscriber(),
                            report.chargingId(),
                            report.kind() == Kind.EVENT ? report.time().toString() : "",
                            report.content())))
            : report.session().toString();
    return new Unfunded(
        Uuid7.at(now),
        Unpaid.NO_LINE,
        report.session(),
        null,
        null,
        token,
        group.code(),
        used.units(),
        null,
        source + ":" + group.code() + ":" + used.sequence(),
        used.at());
  }
}
