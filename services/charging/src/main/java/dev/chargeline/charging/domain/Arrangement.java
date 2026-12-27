package dev.chargeline.charging.domain;

import dev.chargeline.charging.domain.Bucket.Kind;
import dev.chargeline.charging.domain.Bucket.PeriodRef;
import dev.chargeline.charging.domain.Bucket.Source;
import dev.chargeline.charging.domain.Bucket.Unit;
import dev.chargeline.charging.domain.Cycle.Running;
import dev.chargeline.charging.domain.Line.Item;
import dev.chargeline.charging.domain.Plan.Allowance;
import dev.chargeline.charging.domain.Plan.Price;
import dev.chargeline.charging.domain.Plan.PriceKind;
import dev.chargeline.rating.Rounding;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public final class Arrangement {

  public static final Duration AHEAD = Duration.ofHours(24);

  public enum State {
    OPEN,
    UNPAID,
    VOID
  }

  public record PeriodKey(UUID subscriptionId, UUID itemRef, LocalDate periodStart) {

    public String charged() {
      return itemRef + ":" + periodStart;
    }
  }

  public record KnownPeriod(PeriodKey key, LocalDate periodEnd, State state) {

    public KnownPeriod undone() {
      return new KnownPeriod(key, periodEnd, State.VOID);
    }
  }

  public record Scene(
      Account account,
      List<Line> lines,
      Function<UUID, Plan> plans,
      List<KnownPeriod> periods,
      List<Bucket> buckets,
      List<CapPolicy> caps,
      boolean moneyCame) {}

  public record Payment(
      Price price, BigDecimal net, BigDecimal gross, int days, int daysInPeriod) {}

  public record Opening(
      KnownPeriod period,
      Plan plan,
      Instant from,
      Instant to,
      Payment payment,
      BigDecimal available) {}

  public record NewEnd(UUID bucketId, Instant validTo) {}

  public record Changes(
      List<Opening> openings,
      List<Bucket> made,
      List<NewEnd> ends,
      List<KnownPeriod> moved,
      List<Movement> limits,
      Instant renewAt) {}

  private record Place(Line line, Item item, Running period) {

    PeriodKey key() {
      return new PeriodKey(line.id(), item.itemId(), period.days().start());
    }
  }

  private static final Comparator<Place> PLANS_FIRST =
      Comparator.comparing((Place place) -> place.period().start())
          .thenComparing(place -> place.item().role())
          .thenComparing(place -> place.item().from())
          .thenComparing(place -> place.item().itemId());

  private final Account account;
  private final Scene scene;
  private final Instant now;
  private final Supplier<UUID> ids;
  private final List<Running> periods;
  private final Map<PeriodKey, KnownPeriod> known;
  private final Map<Source, Map<String, Bucket>> held;
  private final List<Opening> openings = new ArrayList<>();
  private final List<Bucket> made = new ArrayList<>();
  private final List<Movement> limits = new ArrayList<>();
  private BigDecimal money;

  private Arrangement(Scene scene, Instant now, Supplier<UUID> ids) {
    this.account = scene.account();
    this.scene = scene;
    this.now = now;
    this.ids = ids;
    this.periods = periods(account, now);
    this.known =
        scene.periods().stream().collect(Collectors.toMap(KnownPeriod::key, Function.identity()));
    this.held =
        scene.buckets().stream()
            .collect(
                Collectors.groupingBy(
                    Bucket::source, Collectors.toMap(Bucket::sourceRef, Function.identity())));
  }

  public static Changes of(Scene scene, Instant now, Supplier<UUID> ids) {
    return new Arrangement(scene, now, ids).changes();
  }

  public static List<KnownPeriod> paidForNothing(
      Account account, List<Line> lines, List<KnownPeriod> periods, Instant now) {
    if (!account.isPrepaid()) {
      return List.of();
    }
    Running running = account.cycle().at(now);
    Set<UUID> items =
        lines.stream()
            .flatMap(line -> line.items().stream())
            .filter(item -> !item.isOverAt(running.start()))
            .map(Item::itemId)
            .collect(Collectors.toSet());
    return periods.stream()
        .filter(period -> period.state() == State.OPEN)
        .filter(period -> period.key().periodStart().equals(running.days().start()))
        .filter(period -> !items.contains(period.key().itemRef()))
        .toList();
  }

  private static List<Running> periods(Account account, Instant now) {
    Running running = account.cycle().at(now);
    return account.isPrepaid() || now.isBefore(running.end().minus(AHEAD))
        ? List.of(running)
        : List.of(running, account.cycle().at(running.end()));
  }

  private Changes changes() {
    List<Place> places =
        periods.stream()
            .flatMap(
                period ->
                    scene.lines().stream()
                        .flatMap(
                            line ->
                                line.items().stream().map(item -> new Place(line, item, period)))
                        .filter(place -> isWanted(place.item(), period)))
            .sorted(PLANS_FIRST)
            .toList();
    List<Running> used =
        periods.stream()
            .filter(period -> places.stream().anyMatch(place -> place.period().equals(period)))
            .toList();
    if (account.isPrepaid()) {
      keepTheWallet();
    } else {
      used.forEach(this::keepTheCredit);
    }
    used.forEach(this::keepTheCaps);
    places.forEach(this::open);
    return new Changes(
        List.copyOf(openings), List.copyOf(made), ends(), moved(), List.copyOf(limits), renewAt());
  }

  private boolean isWanted(Item item, Running period) {
    if (!item.runsWithin(period.start(), period.end())) {
      return false;
    }
    return !account.isPrepaid() || !item.from().isAfter(now) && !item.isOverAt(now);
  }

  private void keepTheWallet() {
    Bucket wallet = held(Source.ACCOUNT, account.id().toString());
    if (wallet == null) {
      wallet = Bucket.wallet(ids.get(), account, now);
      made.add(wallet);
    }
    money = wallet.free();
  }

  private void keepTheCredit(Running period) {
    Bucket credit = held(Source.CREDIT, Bucket.creditRef(account, period));
    if (credit == null) {
      made.add(Bucket.credit(ids.get(), account, period));
    } else if (credit.granted().compareTo(account.creditLimit()) != 0) {
      limits.add(
          Movement.granted(
              credit.id(),
              Movement.Kind.LIMIT,
              account.creditLimit().subtract(credit.granted()),
              Movement.RefType.ACCOUNT,
              account.id() + ":" + account.version()));
    }
  }

  private void keepTheCaps(Running period) {
    scene.caps().stream()
        .filter(
            policy -> held(Source.ACCOUNT, Bucket.capRef(account, period, policy.code())) == null)
        .forEach(policy -> made.add(Bucket.cap(ids.get(), account, period, policy)));
  }

  private Bucket held(Source source, String ref) {
    return held.getOrDefault(source, Map.of()).get(ref);
  }

  private void open(Place place) {
    KnownPeriod before = known.get(place.key());
    if (before != null && (before.state() != State.UNPAID || !scene.moneyCame())) {
      return;
    }
    Running period = place.period();
    Item item = place.item();
    Instant from = item.from().isBefore(period.start()) ? period.start() : item.from();
    if (before != null && from.isBefore(now)) {
      from = now;
    }
    Plan plan = scene.plans().apply(item.offeringVersionId());
    LocalDate day = account.cycle().dayOf(from);
    List<Bucket> allowances = allowances(place, plan, from, day);
    Optional<Payment> payment = payment(plan, period, day);
    if (allowances.isEmpty() && payment.isEmpty()) {
      return;
    }
    BigDecimal available = money;
    boolean isPaid = payment.map(due -> due.gross().compareTo(money) <= 0).orElse(true);
    if (!isPaid && before != null) {
      return;
    }
    if (isPaid) {
      payment.ifPresent(due -> money = money.subtract(due.gross()));
      made.addAll(allowances);
    }
    openings.add(
        new Opening(
            new KnownPeriod(place.key(), period.days().end(), isPaid ? State.OPEN : State.UNPAID),
            plan,
            from,
            item.endWithin(period.end()),
            payment.orElse(null),
            available));
  }

  private Optional<Payment> payment(Plan plan, Running period, LocalDate day) {
    if (!account.isPrepaid()) {
      return Optional.empty();
    }
    return plan.fixed(PriceKind.RECURRING)
        .map(
            price -> {
              BigDecimal net = period.days().rest(price.net(), day, account.digits());
              return new Payment(
                  price,
                  net,
                  Rounding.fixedGross(net, price.taxRate(), account.digits()),
                  period.days().daysLeft(day),
                  period.days().days());
            });
  }

  private List<Bucket> allowances(Place place, Plan plan, Instant from, LocalDate day) {
    Running period = place.period();
    boolean begins = !place.item().from().isBefore(period.start());
    List<Bucket> buckets = new ArrayList<>();
    for (int number = 0; number < plan.allowances().size(); number++) {
      Allowance allowance = plan.allowances().get(number);
      long amount =
          switch (allowance.validity()) {
            case CYCLE -> allowance.unit().part(allowance.amount(), period.days(), day);
            case ADDON_CYCLE -> begins ? allowance.amount() : 0;
          };
      if (amount > 0) {
        buckets.add(
            new Bucket(
                ids.get(),
                account.id(),
                allowance.shareable() ? null : place.line().id(),
                Kind.ALLOWANCE,
                Unit.valueOf(allowance.unit().name()),
                null,
                allowance.ratingGroups(),
                BigDecimal.valueOf(amount),
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                allowance.priority(),
                from,
                place.item().endWithin(period.end()),
                Source.PERIOD,
                new PeriodRef(place.item().itemId(), period.days().start(), number).toString()));
      }
    }
    return buckets;
  }

  private List<NewEnd> ends() {
    Map<UUID, Item> items =
        scene.lines().stream()
            .flatMap(line -> line.items().stream())
            .collect(Collectors.toMap(Item::itemId, Function.identity()));
    return scene.buckets().stream()
        .filter(bucket -> !bucket.validTo().equals(end(bucket, items)))
        .map(bucket -> new NewEnd(bucket.id(), end(bucket, items)))
        .toList();
  }

  private Instant end(Bucket bucket, Map<UUID, Item> items) {
    Instant end =
        switch (bucket.source()) {
          case ACCOUNT -> bucket.kind() == Kind.CAP ? endOfPeriod(bucket) : bucket.validTo();
          case CREDIT -> endOfPeriod(bucket);
          case PERIOD -> {
            PeriodRef ref = PeriodRef.of(bucket.sourceRef());
            Item item = items.get(ref.item());
            yield item == null
                ? bucket.validFrom()
                : item.endWithin(
                    periodFrom(ref.start()).map(Running::end).orElse(bucket.validTo()));
          }
        };
    return end.isBefore(bucket.validFrom()) ? bucket.validFrom() : end;
  }

  private Instant endOfPeriod(Bucket limit) {
    return periods.stream()
        .filter(period -> limit.sourceRef().startsWith(Bucket.creditRef(account, period)))
        .findFirst()
        .map(Running::end)
        .orElse(limit.validTo());
  }

  private Optional<Running> periodFrom(LocalDate start) {
    return periods.stream().filter(period -> period.days().start().equals(start)).findFirst();
  }

  private List<KnownPeriod> moved() {
    return scene.periods().stream()
        .map(
            before ->
                periodFrom(before.key().periodStart())
                    .map(period -> period.days().end())
                    .filter(end -> !end.equals(before.periodEnd()))
                    .map(end -> new KnownPeriod(before.key(), end, before.state()))
                    .orElse(null))
        .filter(Objects::nonNull)
        .toList();
  }

  private Instant renewAt() {
    List<Item> open =
        scene.lines().stream()
            .flatMap(line -> line.items().stream())
            .filter(item -> !item.isOverAt(now))
            .toList();
    if (open.isEmpty()) {
      return null;
    }
    Instant end = periods.getLast().end();
    if (!account.isPrepaid()) {
      return end.minus(AHEAD);
    }
    return Stream.concat(
            Stream.of(end), open.stream().map(Item::from).filter(from -> from.isAfter(now)))
        .min(Comparator.naturalOrder())
        .orElseThrow();
  }
}
