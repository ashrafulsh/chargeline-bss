package dev.chargeline.charging.domain;

import static java.math.BigDecimal.ZERO;

import dev.chargeline.charging.domain.Charge.Explanation;
import dev.chargeline.charging.domain.Charge.Part;
import dev.chargeline.charging.domain.Line.Item;
import dev.chargeline.charging.domain.Plan.Price;
import dev.chargeline.charging.domain.Plan.PriceKind;
import dev.chargeline.charging.domain.SessionOutcome.Unfunded;
import dev.chargeline.charging.domain.SessionOutcome.Unpaid;
import dev.chargeline.charging.domain.SessionScene.ServedLine;
import dev.chargeline.rating.Allowance;
import dev.chargeline.rating.BucketView;
import dev.chargeline.rating.Counted;
import dev.chargeline.rating.Counter;
import dev.chargeline.rating.CounterKey;
import dev.chargeline.rating.FromAllowance;
import dev.chargeline.rating.FromWallet;
import dev.chargeline.rating.Limit;
import dev.chargeline.rating.Money;
import dev.chargeline.rating.NoPrice;
import dev.chargeline.rating.OnTheBill;
import dev.chargeline.rating.PriceRule;
import dev.chargeline.rating.Rated;
import dev.chargeline.rating.RatingGroup;
import dev.chargeline.rating.RatingInput;
import dev.chargeline.rating.RatingKernel;
import dev.chargeline.rating.Shortage;
import dev.chargeline.rating.Situation;
import dev.chargeline.rating.Step;
import dev.chargeline.rating.Tariff;
import dev.chargeline.rating.Wallet;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

final class Booking {

  record Priced(Plan plan, Price price, PriceRule rule) {}

  record Usage(
      UUID session,
      Charge.Source source,
      String ref,
      int group,
      Instant from,
      Instant to,
      long bookedBefore,
      int version,
      Plan offer) {

    Usage(
        UUID session,
        Charge.Source source,
        String ref,
        int group,
        Instant from,
        Instant to,
        long bookedBefore) {
      this(session, source, ref, group, from, to, bookedBefore, 1, null);
    }

    Optional<RatingGroup> known() {
      return Arrays.stream(RatingGroup.values()).filter(one -> one.code() == group).findFirst();
    }
  }

  record Booked(Match match, Map<UUID, BigDecimal> spent) {}

  private static final UUID NO_CAP = new UUID(0, 0);

  private final SessionScene scene;
  private final Account account;
  private final ServedLine line;
  private final Function<UUID, Optional<Plan>> plans;
  private final Instant now;
  private final Supplier<UUID> ids;
  private final List<Bucket> before;
  private final Map<UUID, Bucket> buckets = new LinkedHashMap<>();
  private final Map<UUID, BigDecimal> smallestSteps = new HashMap<>();
  private final List<Charge> charges = new ArrayList<>();
  private final List<Unfunded> unfunded = new ArrayList<>();

  Booking(
      SessionScene scene, Function<UUID, Optional<Plan>> plans, Instant now, Supplier<UUID> ids) {
    this.scene = scene;
    this.account = scene.account();
    this.line = scene.line();
    this.plans = plans;
    this.now = now;
    this.ids = ids;
    this.before = scene.buckets();
    before.forEach(bucket -> buckets.put(bucket.id(), bucket));
  }

  List<Charge> charges() {
    return charges;
  }

  List<Unfunded> unfunded() {
    return unfunded;
  }

  List<Crossing> crossings() {
    return before.stream()
        .flatMap(
            bucket ->
                Crossing.between(
                    bucket, bucket(bucket.id()), smallestSteps.getOrDefault(bucket.id(), ZERO))
                    .stream())
        .toList();
  }

  Bucket bucket(UUID id) {
    return buckets.get(id);
  }

  Instant ratedAt(Instant event) {
    return event.isAfter(now) ? now : event;
  }

  List<Movement> paidDirectly(Map<UUID, BigDecimal> spent) {
    return spent.entrySet().stream()
        .map(
            paid ->
                Movement.used(
                    paid.getKey(), Movement.Kind.SETTLE, paid.getValue(), charges.getLast().id()))
        .toList();
  }

  Booked book(Usage usage, Match match) {
    long due = Math.subtractExact(match.bookedUnits(), usage.bookedBefore());
    if (due == 0) {
      return new Booked(match, Map.of());
    }
    Instant at = ratedAt(usage.to());
    RatingGroup known = usage.known().orElse(null);
    if (known == RatingGroup.ZERO_RATED) {
      free(usage, match, due);
      return new Booked(match, Map.of());
    }
    Optional<Priced> priced =
        known == null ? Optional.empty() : priceOf(plansFor(usage, at), known);
    if (priced.isEmpty()) {
      unpaid(usage, Unpaid.NO_PRICE, match, due, null, at);
      return new Booked(match, Map.of());
    }
    Situation situation = situation(known, at, priced.get(), match);
    return switch (RatingKernel.rate(new RatingInput(situation, due))) {
      case NoPrice _ -> throw new IllegalStateException("a price was given for group " + known);
      case Rated rated -> charged(usage, match, priced.get(), rated);
    };
  }

  private Booked charged(Usage usage, Match match, Priced priced, Rated rated) {
    Match counted = match.counted(rated.counter().key().priceId(), rated.counter().units());
    rated
        .unfunded()
        .ifPresent(
            rest ->
                unpaid(
                    usage,
                    rest.reason() == Shortage.CAP ? Unpaid.CAP : Unpaid.FUNDS,
                    match,
                    rest.units(),
                    rest.listValue(),
                    usage.to()));

    Map<UUID, BigDecimal> spent = new LinkedHashMap<>();
    long fromAllowance = 0;
    long fromMoney = 0;
    long steps = 0;
    for (Step step : rated.steps()) {
      switch (step) {
        case FromAllowance part -> {
          fromAllowance += part.units();
          spent.put(part.bucket(), BigDecimal.valueOf(part.units()));
        }
        case FromWallet part -> {
          fromMoney += part.units();
          steps += part.steps();
          spent.put(part.bucket(), part.gross());
        }
        case OnTheBill part -> {
          fromMoney += part.units();
          steps += part.steps();
        }
        case dev.chargeline.rating.Unfunded _ -> {}
      }
    }
    if (fromAllowance + fromMoney == 0) {
      return new Booked(counted, Map.of());
    }
    for (Counted limit : rated.counted()) {
      spent.put(limit.limit(), limit.net());
      smallestSteps.merge(limit.limit(), priced.rule().net(), BigDecimal::min);
    }
    spent.values().removeIf(amount -> amount.signum() == 0);
    spent.forEach((bucket, used) -> change(bucket, used, ZERO));

    BigDecimal net = rated.net();
    BigDecimal gross = account.isPrepaid() ? rated.fromWallet() : net;
    charges.add(
        charge(
            usage,
            match,
            priced.plan(),
            priced.price().taxCategory(),
            fromAllowance,
            fromMoney,
            steps * priced.rule().step(),
            net,
            gross,
            new Explanation(
                priced.plan().name(),
                priced.price().net(),
                priced.price().taxRate(),
                null,
                null,
                parts(rated))));
    return new Booked(counted, spent);
  }

  private void free(Usage usage, Match match, long due) {
    Optional<Plan> plan =
        plansFor(usage, usage.to()).filter(one -> !one.prices().isEmpty()).findFirst();
    if (plan.isEmpty()) {
      unpaid(usage, Unpaid.NO_PRICE, match, due, null, usage.to());
      return;
    }
    Price any = plan.get().prices().getFirst();
    charges.add(
        charge(
            usage,
            match,
            plan.get(),
            any.taxCategory(),
            due,
            0,
            0,
            ZERO,
            ZERO,
            new Explanation(plan.get().name(), ZERO, any.taxRate(), null, null, List.of())));
  }

  private Charge charge(
      Usage usage,
      Match match,
      Plan plan,
      String taxCategory,
      long fromAllowance,
      long fromMoney,
      long billed,
      BigDecimal net,
      BigDecimal gross,
      Explanation explanation) {
    Instant end = usage.to();
    Cycle.Running period = account.cycle().at(ratedAt(end));
    return new Charge(
        ids.get(),
        usage.source(),
        usage.ref(),
        match.id(),
        usage.version(),
        account.id(),
        line.id(),
        usage.group(),
        usage.from(),
        end,
        BigDecimal.valueOf(fromAllowance + fromMoney),
        BigDecimal.valueOf(fromAllowance),
        BigDecimal.valueOf(fromMoney),
        BigDecimal.valueOf(billed),
        net,
        gross.subtract(net),
        gross,
        account.currency(),
        plan.versionId(),
        taxCategory,
        period.days().start(),
        period.days().end(),
        usage.source() == Charge.Source.RECORD ? explanation.of(match) : explanation,
        null);
  }

  private static List<Part> parts(Rated rated) {
    Stream<Part> steps =
        rated.steps().stream()
            .map(
                step ->
                    switch (step) {
                      case FromAllowance part ->
                          new Part(
                              Part.Kind.ALLOWANCE,
                              part.bucket(),
                              BigDecimal.valueOf(part.units()),
                              null,
                              null,
                              BigDecimal.valueOf(part.before()),
                              BigDecimal.valueOf(part.after()));
                      case FromWallet part ->
                          new Part(
                              Part.Kind.WALLET,
                              part.bucket(),
                              BigDecimal.valueOf(part.units()),
                              part.steps(),
                              part.gross(),
                              BigDecimal.valueOf(part.counterBefore()),
                              BigDecimal.valueOf(part.counterAfter()));
                      case OnTheBill part ->
                          new Part(
                              Part.Kind.BILL,
                              null,
                              BigDecimal.valueOf(part.units()),
                              part.steps(),
                              part.net(),
                              BigDecimal.valueOf(part.counterBefore()),
                              BigDecimal.valueOf(part.counterAfter()));
                      case dev.chargeline.rating.Unfunded part ->
                          new Part(
                              Part.Kind.UNFUNDED,
                              null,
                              BigDecimal.valueOf(part.units()),
                              null,
                              part.listValue(),
                              null,
                              null);
                    });
    Stream<Part> limits =
        rated.counted().stream()
            .map(
                limit ->
                    new Part(
                        Part.Kind.LIMIT,
                        limit.limit(),
                        null,
                        null,
                        limit.net(),
                        limit.usedBefore(),
                        limit.usedAfter()));
    return Stream.concat(steps, limits).toList();
  }

  private void unpaid(
      Usage usage, Unpaid reason, Match match, long units, BigDecimal value, Instant at) {
    unfunded.add(
        new Unfunded(
            ids.get(),
            reason,
            usage.session(),
            match.id(),
            account.id(),
            null,
            match.ratingGroup(),
            units,
            value,
            usage.ref(),
            usage.version(),
            at));
  }

  void change(UUID bucket, BigDecimal used, BigDecimal held) {
    buckets.computeIfPresent(bucket, (id, before) -> before.moved(used, held));
  }

  Situation situation(RatingGroup group, Instant at, Priced priced, Match match) {
    long counted = match == null ? 0 : match.counters().getOrDefault(priced.rule().id(), 0L);
    Tariff tariff =
        new Tariff(priced.rule(), new Counter(new CounterKey(priced.rule().id()), counted));
    return new Situation(
        group,
        at,
        Optional.of(tariff),
        money(),
        Stream.concat(
                buckets.values().stream()
                    .filter(bucket -> bucket.kind() != Bucket.Kind.WALLET)
                    .filter(bucket -> bucket.ratingGroups().contains(group.code()))
                    .map(bucket -> view(bucket, group)),
                Stream.of(group)
                    .filter(one -> !scene.isCapped(one.code(), at))
                    .map(one -> nothingAllowed(one, at)))
            .toList());
  }

  private Money money() {
    if (!account.isPrepaid()) {
      return Money.BILL;
    }
    Bucket wallet =
        buckets.values().stream()
            .filter(bucket -> bucket.kind() == Bucket.Kind.WALLET)
            .findFirst()
            .orElseThrow();
    return new Wallet(wallet.id(), wallet.free());
  }

  private static BucketView nothingAllowed(RatingGroup group, Instant at) {
    return new Limit(
        NO_CAP, Limit.Kind.CAP, Set.of(group), at, at.plusSeconds(1), ZERO, ZERO, ZERO, false);
  }

  private static BucketView view(Bucket bucket, RatingGroup asked) {
    Set<RatingGroup> groups =
        bucket.ratingGroups().stream().map(RatingGroup::ofCode).collect(Collectors.toSet());
    return bucket.kind() == Bucket.Kind.ALLOWANCE
        ? new Allowance(
            bucket.id(),
            asked.unit(),
            groups,
            bucket.validFrom(),
            bucket.validTo(),
            bucket.priority(),
            bucket.free().longValue(),
            bucket.subscriptionId() == null)
        : new Limit(
            bucket.id(),
            Limit.Kind.valueOf(bucket.kind().name()),
            groups,
            bucket.validFrom(),
            bucket.validTo(),
            bucket.granted(),
            bucket.used(),
            bucket.reserved(),
            bucket.liftedAt() != null);
  }

  Optional<Priced> priceOf(RatingGroup group, Instant at) {
    return priceOf(plansAt(at), group);
  }

  private Stream<Plan> plansFor(Usage usage, Instant at) {
    return usage.offer() == null ? plansAt(at) : Stream.of(usage.offer());
  }

  private Stream<Plan> plansAt(Instant at) {
    return itemsAt(at).stream()
        .map(item -> plans.apply(item.offeringVersionId()))
        .flatMap(Optional::stream);
  }

  private static Optional<Priced> priceOf(Stream<Plan> offers, RatingGroup group) {
    return offers
        .flatMap(
            plan ->
                plan.prices().stream()
                    .filter(price -> price.kind() == PriceKind.USAGE)
                    .filter(price -> price.ratingGroup() == group.code())
                    .map(price -> new Priced(plan, price, rule(plan, price))))
        .findFirst();
  }

  private static PriceRule rule(Plan plan, Price price) {
    String name = plan.versionId() + ":" + price.ratingGroup();
    return new PriceRule(
        UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8)),
        price.minimumUnits() == null ? 0 : price.minimumUnits(),
        price.stepUnits(),
        price.net(),
        price.gross());
  }

  private List<Item> itemsAt(Instant at) {
    List<Item> items =
        line.items().stream()
            .filter(item -> item.isRunningAt(at))
            .sorted(Comparator.comparing(Item::role))
            .collect(Collectors.toCollection(ArrayList::new));
    if (items.isEmpty() || items.getFirst().role() != Line.Role.MAIN) {
      line.items().stream()
          .filter(item -> item.role() == Line.Role.MAIN)
          .max(Comparator.comparing(Item::from))
          .ifPresent(item -> items.add(0, item));
    }
    return items;
  }
}
