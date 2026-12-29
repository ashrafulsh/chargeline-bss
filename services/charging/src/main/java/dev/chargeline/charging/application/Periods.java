package dev.chargeline.charging.application;

import dev.chargeline.charging.domain.Account;
import dev.chargeline.charging.domain.Arrangement;
import dev.chargeline.charging.domain.Arrangement.Changes;
import dev.chargeline.charging.domain.Arrangement.KnownPeriod;
import dev.chargeline.charging.domain.Arrangement.Opening;
import dev.chargeline.charging.domain.Arrangement.Scene;
import dev.chargeline.charging.domain.Arrangement.State;
import dev.chargeline.charging.domain.Bucket;
import dev.chargeline.charging.domain.Charge;
import dev.chargeline.charging.domain.Line;
import dev.chargeline.charging.domain.Line.Item;
import dev.chargeline.charging.domain.SessionScene;
import dev.chargeline.charging.domain.SessionScene.Use;
import dev.chargeline.platform.core.Uuid7;
import dev.chargeline.platform.messaging.EventTopic;
import dev.chargeline.platform.messaging.Outbox;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

@Component
public class Periods {

  public static final EventTopic TOPIC = EventTopic.kept("charging.balance.v1", Duration.ofDays(7));

  private record PeriodEvent(
      UUID accountId,
      UUID customerId,
      UUID subscriptionId,
      UUID itemId,
      UUID offeringVersionId,
      String offer,
      LocalDate periodStart,
      LocalDate periodEnd,
      Instant from,
      Instant to,
      BigDecimal price,
      BigDecimal available,
      String currency) {}

  private final BalanceBook book;
  private final PeriodTable table;
  private final Plans plans;
  private final CapPolicies caps;
  private final Charges charges;
  private final Outbox outbox;
  private final Clock clock;
  private final MeterRegistry metrics;

  Periods(
      BalanceBook book,
      PeriodTable table,
      Plans plans,
      CapPolicies caps,
      Charges charges,
      Outbox outbox,
      Clock clock,
      MeterRegistry metrics) {
    this.book = book;
    this.table = table;
    this.plans = plans;
    this.caps = caps;
    this.charges = charges;
    this.outbox = outbox;
    this.clock = clock;
    this.metrics = metrics;
    Stream.of(State.OPEN, State.UNPAID).forEach(this::counted);
  }

  public void arrange(UUID id) {
    arrange(book.lock(id).orElseThrow(), false);
  }

  Optional<SessionScene> upToDate(
      Supplier<Optional<SessionScene>> scene, List<Use> uses, Instant now) {
    return allUpToDate(() -> scene.get().stream().toList(), List.of(uses), now).stream()
        .findFirst();
  }

  List<SessionScene> allUpToDate(
      Supplier<List<SessionScene>> scenes, List<List<Use>> uses, Instant now) {
    List<SessionScene> found = scenes.get();
    Collection<Account> behind =
        found.stream()
            .filter(scene -> isDue(scene.account(), now) || scene.policies().isEmpty())
            .map(SessionScene::account)
            .collect(Collectors.toMap(Account::id, Function.identity(), (one, same) -> one))
            .values();
    if (!behind.isEmpty()) {
      behind.forEach(account -> arrange(account, false));
      found = scenes.get();
    }
    Map<String, Bucket> missing = new LinkedHashMap<>();
    for (int number = 0; number < found.size(); number++) {
      found
          .get(number)
          .missingCaps(uses.get(number), now, () -> Uuid7.at(now))
          .forEach(cap -> missing.putIfAbsent(cap.sourceRef(), cap));
    }
    if (missing.isEmpty()) {
      return found;
    }
    book.openCaps(List.copyOf(missing.values()));
    return scenes.get();
  }

  private static boolean isDue(Account account, Instant now) {
    return account.renewAt() != null && !account.renewAt().isAfter(now);
  }

  void arrange(Account account, boolean moneyCame) {
    Instant now = clock.instant();
    Instant start = account.cycle().at(now).start();
    List<Line> lines = table.lines(account.id());
    List<KnownPeriod> known = table.periods(lines, account.cycle().at(now).days().start());
    List<KnownPeriod> undone = Arrangement.paidForNothing(account, lines, known, now);
    if (!undone.isEmpty()) {
      giveBack(account, undone);
      known = table.periods(lines, account.cycle().at(now).days().start());
    }
    List<Bucket> buckets = book.living(account, now);
    Changes changes =
        Arrangement.of(
            new Scene(
                account,
                lines,
                plans.of(
                    lines.stream()
                        .flatMap(line -> line.items().stream())
                        .filter(item -> item.to() == null || item.to().isAfter(start))
                        .map(Item::offeringVersionId)
                        .toList()),
                known,
                buckets,
                caps.all(),
                moneyCame),
            now,
            () -> Uuid7.at(now));
    book.end(changes.ends());
    book.open(changes.made());
    book.post(changes.limits());
    pay(account, changes, buckets, now);
    List<KnownPeriod> periods =
        Stream.concat(changes.openings().stream().map(Opening::period), changes.moved().stream())
            .toList();
    if (!periods.isEmpty()) {
      table.save(periods);
    }
    if (!Objects.equals(changes.renewAt(), account.renewAt())) {
      table.renewAt(account.id(), changes.renewAt());
    }
    tell(account, changes.openings());
  }

  private void giveBack(Account account, List<KnownPeriod> undone) {
    book.reverse(
        account,
        Charge.Source.RENEWAL,
        undone.stream().map(period -> period.key().charged()).toList());
    table.save(undone.stream().map(KnownPeriod::undone).toList());
  }

  private void pay(Account account, Changes changes, List<Bucket> held, Instant now) {
    List<Charge> renewals =
        changes.openings().stream()
            .filter(opening -> opening.payment() != null)
            .filter(opening -> opening.period().state() == State.OPEN)
            .map(opening -> Charge.renewal(Uuid7.at(now), account, opening))
            .toList();
    if (!renewals.isEmpty()) {
      UUID wallet =
          Stream.concat(held.stream(), changes.made().stream())
              .filter(bucket -> bucket.kind() == Bucket.Kind.WALLET)
              .findFirst()
              .orElseThrow()
              .id();
      book.pay(account, wallet, renewals);
    }
  }

  private void tell(Account account, List<Opening> openings) {
    if (openings.isEmpty()) {
      return;
    }
    outbox.publish(
        TOPIC,
        openings.stream()
            .map(
                opening ->
                    Charges.message(
                        account,
                        opening.period().state() == State.OPEN
                            ? "period.renewed"
                            : "period.renewal-failed",
                        event(account, opening)))
            .toList());
    openings.forEach(opening -> counted(opening.period().state()).increment());
  }

  private static PeriodEvent event(Account account, Opening opening) {
    KnownPeriod period = opening.period();
    boolean isPaid = opening.payment() != null;
    return new PeriodEvent(
        account.id(),
        account.customerId(),
        period.key().subscriptionId(),
        period.key().itemRef(),
        opening.plan().versionId(),
        opening.plan().name(),
        period.key().periodStart(),
        period.periodEnd(),
        opening.from(),
        opening.to(),
        isPaid ? opening.payment().gross() : null,
        isPaid && period.state() == State.UNPAID ? opening.available() : null,
        account.currency());
  }

  private io.micrometer.core.instrument.Counter counted(State state) {
    return metrics.counter("cl.renewals", "result", state.name());
  }
}
