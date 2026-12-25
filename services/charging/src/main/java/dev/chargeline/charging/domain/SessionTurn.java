package dev.chargeline.charging.domain;

import static java.math.BigDecimal.ZERO;

import dev.chargeline.charging.domain.Charge.Explanation;
import dev.chargeline.charging.domain.Charge.Part;
import dev.chargeline.charging.domain.Line.Item;
import dev.chargeline.charging.domain.Plan.Price;
import dev.chargeline.charging.domain.Plan.PriceKind;
import dev.chargeline.charging.domain.SessionOutcome.Done;
import dev.chargeline.charging.domain.SessionOutcome.End;
import dev.chargeline.charging.domain.SessionOutcome.Ended;
import dev.chargeline.charging.domain.SessionOutcome.Reserved;
import dev.chargeline.charging.domain.SessionOutcome.Unfunded;
import dev.chargeline.charging.domain.SessionOutcome.Unpaid;
import dev.chargeline.charging.domain.SessionOutcome.Work;
import dev.chargeline.charging.domain.SessionScene.Held;
import dev.chargeline.charging.domain.SessionScene.Match;
import dev.chargeline.charging.domain.SessionScene.Operation;
import dev.chargeline.charging.domain.SessionScene.Place;
import dev.chargeline.charging.domain.SessionScene.Session;
import dev.chargeline.charging.domain.SessionScene.State;
import dev.chargeline.charging.domain.UsageReport.Anomaly;
import dev.chargeline.charging.domain.UsageReport.Container;
import dev.chargeline.charging.domain.UsageReport.Group;
import dev.chargeline.charging.domain.UsageReport.Kind;
import dev.chargeline.charging.domain.Verdict.Code;
import dev.chargeline.charging.domain.Verdict.GroupResult;
import dev.chargeline.charging.domain.Verdict.Quota;
import dev.chargeline.charging.domain.Verdict.Result;
import dev.chargeline.rating.Allowance;
import dev.chargeline.rating.BucketView;
import dev.chargeline.rating.Counter;
import dev.chargeline.rating.CounterKey;
import dev.chargeline.rating.FromAllowance;
import dev.chargeline.rating.FromWallet;
import dev.chargeline.rating.Grant;
import dev.chargeline.rating.Hold;
import dev.chargeline.rating.Limit;
import dev.chargeline.rating.Money;
import dev.chargeline.rating.MoneyHold;
import dev.chargeline.rating.NoPrice;
import dev.chargeline.rating.OnTheBill;
import dev.chargeline.rating.PriceRule;
import dev.chargeline.rating.QuotaInput;
import dev.chargeline.rating.QuotaPolicy;
import dev.chargeline.rating.Rated;
import dev.chargeline.rating.RatingGroup;
import dev.chargeline.rating.RatingInput;
import dev.chargeline.rating.RatingKernel;
import dev.chargeline.rating.Refusal;
import dev.chargeline.rating.Shortage;
import dev.chargeline.rating.Situation;
import dev.chargeline.rating.Step;
import dev.chargeline.rating.Tariff;
import dev.chargeline.rating.UnitHold;
import dev.chargeline.rating.Wallet;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public final class SessionTurn {

  private record Priced(Plan plan, Price price, PriceRule rule) {}

  private static final int LONGEST_VALIDITY = 3600;
  private static final Duration GRACE = Duration.ofSeconds(300);
  private static final Set<Code> NOT_SERVED =
      EnumSet.of(Code.QUOTA_LIMIT_REACHED, Code.RATING_FAILED);

  private final SessionScene scene;
  private final UsageReport report;
  private final Function<UUID, Optional<Plan>> plans;
  private final Instant now;
  private final Supplier<UUID> ids;
  private final UUID sessionId;
  private final Set<Anomaly> anomalies = EnumSet.noneOf(Anomaly.class);
  private final Map<UUID, Bucket> buckets = new LinkedHashMap<>();
  private final List<Held> held;
  private final Map<Integer, Match> matches = new LinkedHashMap<>();
  private final List<Ended> ended = new ArrayList<>();
  private final List<Reserved> reserved = new ArrayList<>();
  private final List<Movement> movements = new ArrayList<>();
  private final List<Place> containers = new ArrayList<>();
  private final List<Charge> charges = new ArrayList<>();
  private final List<Unfunded> unfunded = new ArrayList<>();
  private int validity = LONGEST_VALIDITY;

  private SessionTurn(
      SessionScene scene,
      UsageReport report,
      Function<UUID, Optional<Plan>> plans,
      Instant now,
      Supplier<UUID> ids) {
    this.scene = scene;
    this.report = report;
    this.plans = plans;
    this.now = now;
    this.ids = ids;
    this.sessionId = report.session() == null ? ids.get() : report.session();
    this.held = new ArrayList<>(scene.held());
    scene.buckets().forEach(bucket -> buckets.put(bucket.id(), bucket));
    scene.matches().forEach(match -> matches.put(match.ratingGroup(), match));
    anomalies.addAll(report.anomalies());
  }

  public static SessionOutcome of(
      SessionScene scene,
      UsageReport report,
      Function<UUID, Optional<Plan>> plans,
      Instant now,
      Supplier<UUID> ids) {
    return new SessionTurn(scene, report, plans, now, ids).taken();
  }

  private SessionOutcome taken() {
    Session before = scene.session();
    if (before != null && !before.clientId().equals(report.client().id())) {
      return refused(Result.SESSION_UNKNOWN, Anomaly.FOREIGN_SESSION);
    }
    Operation done = scene.operation();
    if (done != null) {
      return done.kind() == report.kind() && done.content().equals(report.content())
          ? new SessionOutcome(done.verdict(), true, Set.of(), null)
          : contradicted(Anomaly.CONTENT_CHANGED);
    }
    if (before != null && report.sequence() <= before.lastSequence()) {
      return contradicted(Anomaly.SEQUENCE_BACK);
    }
    if (before == null && report.chargingId() == null && report.client().filesToo()) {
      return refused(Result.INCOMPLETE, Anomaly.NO_CHARGING_ID);
    }
    noteWhatIsOdd();

    freeWhatComesBack();
    report.groups().forEach(this::settle);
    boolean isBooked = !containers.isEmpty();
    if (report.kind() == Kind.RELEASE) {
      return finished(State.RELEASED, Result.RELEASED, List.of());
    }
    if (scene.line().barred()) {
      if (report.kind() == Kind.CREATE) {
        return isBooked
            ? finished(State.ABORTED, Result.REJECTED, List.of())
            : refused(Result.REJECTED);
      }
      return finished(stateNow(), Result.REJECTED, List.of());
    }
    if (stateNow() != State.OPEN) {
      return finished(
          stateNow(),
          Result.UPDATED,
          report.groups().stream()
              .map(group -> new GroupResult(group.code(), Code.END_USER_SERVICE_DENIED, null))
              .toList());
    }
    List<GroupResult> results = report.groups().stream().map(this::served).toList();
    if (report.kind() == Kind.CREATE) {
      return !isBooked && nobodyIsServed(results)
          ? refused(Result.NO_QUOTA)
          : finished(State.OPEN, Result.OPENED, results);
    }
    return finished(State.OPEN, Result.UPDATED, results);
  }

  private State stateNow() {
    if (scene.session() != null && !scene.session().isOpen()) {
      return scene.session().state();
    }
    return scene.line().ended() ? State.ABORTED : State.OPEN;
  }

  private void noteWhatIsOdd() {
    Session before = scene.session();
    if (before == null && report.kind() != Kind.CREATE) {
      anomalies.add(Anomaly.UNKNOWN_SESSION);
    }
    if (before != null && report.sequence() > before.lastSequence() + 1) {
      anomalies.add(Anomaly.SEQUENCE_GAP);
    }
    if (!scene.line().named()) {
      anomalies.add(Anomaly.OTHER_SUBSCRIBER);
    }
  }

  private static boolean nobodyIsServed(List<GroupResult> results) {
    return !results.isEmpty()
        && results.stream().allMatch(result -> NOT_SERVED.contains(result.code()));
  }

  private SessionOutcome refused(Result result, Anomaly... odd) {
    return new SessionOutcome(
        Verdict.refused(result, now, report.sequence()), false, Set.of(odd), null);
  }

  private SessionOutcome contradicted(Anomaly odd) {
    Set<Anomaly> all = EnumSet.of(odd);
    all.addAll(scene.session().anomalies());
    return new SessionOutcome(
        Verdict.refused(Result.INCOMPLETE, now, report.sequence()),
        false,
        Set.of(odd),
        work(scene.session().noted(all), 0, null));
  }

  private SessionOutcome finished(State state, Result result, List<GroupResult> results) {
    if (state != State.OPEN) {
      List.copyOf(held).stream()
          .map(Held::ratingGroup)
          .distinct()
          .forEach(group -> giveBack(group, Map.of()));
    }
    if (report.kind() == Kind.RELEASE) {
      matches.replaceAll((group, match) -> endedBy(match, report.time()));
    }
    Verdict verdict =
        new Verdict(
            result,
            sessionId,
            now,
            report.sequence(),
            scene.account().isPrepaid(),
            List.copyOf(results));
    boolean wasOpen = scene.session() != null && scene.session().isOpen();
    int opened = (state == State.OPEN ? 1 : 0) - (wasOpen ? 1 : 0);
    Done operation =
        new Done(report.sequence(), report.kind(), report.content(), result.status(), verdict, now);
    return new SessionOutcome(
        verdict, false, Set.copyOf(anomalies), work(sessionAfter(state), opened, operation));
  }

  private Work work(Session session, int opened, Done operation) {
    return new Work(
        scene.account().id(),
        scene.line().id(),
        session,
        opened,
        ended,
        reserved,
        movements,
        matches.values().stream().filter(match -> !scene.matches().contains(match)).toList(),
        containers,
        charges,
        unfunded,
        operation);
  }

  private Session sessionAfter(State state) {
    Session before = scene.session();
    Set<Anomaly> all = EnumSet.copyOf(anomalies);
    if (before != null) {
      all.addAll(before.anomalies());
    }
    boolean isOpen = state == State.OPEN;
    Instant closed = before != null && before.closedAt() != null ? before.closedAt() : now;
    return new Session(
        sessionId,
        report.client().id(),
        before == null ? report.chargingId() : before.chargingId(),
        state,
        report.sequence(),
        report.notifyUri() != null || before == null ? report.notifyUri() : before.notifyUri(),
        all,
        knownSince(),
        before == null ? now : before.openedAt(),
        now,
        isOpen ? now.plusSeconds(validity).plus(GRACE) : closed,
        isOpen ? null : closed);
  }

  private Instant knownSince() {
    if (scene.session() != null) {
      return scene.session().knownSince();
    }
    return report.kind() == Kind.CREATE && !report.repeated() ? report.time() : null;
  }

  private String chargingId() {
    return scene.session() == null ? report.chargingId() : scene.session().chargingId();
  }

  private void freeWhatComesBack() {
    boolean isEnd = report.kind() == Kind.RELEASE || stateNow() != State.OPEN;
    Set<Integer> returned =
        report.groups().stream()
            .filter(Group::returnsItsQuota)
            .map(Group::code)
            .collect(Collectors.toSet());
    held.stream()
        .filter(one -> isEnd || returned.contains(one.ratingGroup()))
        .forEach(one -> change(one.bucketId(), ZERO, one.amount().negate()));
  }

  private void settle(Group group) {
    if (!group.returnsItsQuota()) {
      return;
    }
    List<Container> fresh =
        group.used().stream()
            .filter(one -> !scene.known().contains(new Place(group.code(), one.sequence())))
            .toList();
    fresh.forEach(one -> containers.add(new Place(group.code(), one.sequence())));
    giveBack(group.code(), booked(group, fresh));
  }

  private void giveBack(int group, Map<UUID, BigDecimal> booked) {
    Map<UUID, BigDecimal> spent = new LinkedHashMap<>(booked);
    for (Held one : held) {
      if (one.ratingGroup() == group) {
        BigDecimal used = spent.getOrDefault(one.bucketId(), ZERO);
        spent.remove(one.bucketId());
        ended.add(new Ended(one.id(), used.signum() == 0 ? End.RELEASED : End.SETTLED));
        movements.add(Movement.givenBack(one.id(), one.bucketId(), one.amount(), used));
      }
    }
    held.removeIf(one -> one.ratingGroup() == group);
    if (!spent.isEmpty()) {
      UUID charge = charges.getLast().id();
      spent.forEach(
          (bucket, used) ->
              movements.add(Movement.used(bucket, Movement.Kind.SETTLE, used, charge)));
    }
  }

  private Map<UUID, BigDecimal> booked(Group group, List<Container> fresh) {
    Instant opened = knownSince();
    Match match = matches.get(group.code());
    if (match == null) {
      if (opened == null && fresh.isEmpty()) {
        return Map.of();
      }
      match = newMatch(group.code(), opened == null ? earliest(fresh) : opened, opened);
    }
    matches.put(group.code(), match);
    Map<UUID, BigDecimal> spent = new LinkedHashMap<>();
    for (List<Container> part : byPeriod(fresh)) {
      bookedPart(group, part).forEach((bucket, used) -> spent.merge(bucket, used, BigDecimal::add));
    }
    return spent;
  }

  private Collection<List<Container>> byPeriod(List<Container> fresh) {
    return fresh.stream()
        .collect(
            Collectors.groupingBy(
                one -> scene.account().cycle().at(ratedAt(one.at())).start(),
                TreeMap::new,
                Collectors.toList()))
        .values();
  }

  private Instant ratedAt(Instant event) {
    return event.isAfter(now) ? now : event;
  }

  private Map<UUID, BigDecimal> bookedPart(Group group, List<Container> part) {
    Match match = matches.get(group.code());
    long units = part.stream().mapToLong(Container::units).reduce(0, Math::addExact);
    long online = Math.addExact(match.onlineUnits(), units);
    long all = Math.max(online, match.recordUnits());
    long due = all - match.bookedUnits();
    Match after = reported(match, part, online, all);
    matches.put(group.code(), after);
    return due == 0 ? Map.of() : rated(group, part, after, due);
  }

  private Match newMatch(int group, Instant from, Instant opened) {
    return new Match(
        ids.get(),
        group,
        chargingId(),
        opened,
        report.client().filesToo(),
        from,
        from,
        null,
        0,
        0,
        0,
        Map.of());
  }

  private static Match reported(Match match, List<Container> fresh, long online, long booked) {
    Instant from = earliest(fresh);
    Instant to = latest(fresh);
    return new Match(
        match.id(),
        match.ratingGroup(),
        match.chargingId(),
        match.openedAt(),
        match.filesExpected(),
        from.isBefore(match.fromAt()) ? from : match.fromAt(),
        to.isAfter(match.toAt()) ? to : match.toAt(),
        match.endedAt(),
        online,
        match.recordUnits(),
        booked,
        match.counters());
  }

  private static Match endedBy(Match match, Instant moment) {
    return new Match(
        match.id(),
        match.ratingGroup(),
        match.chargingId(),
        match.openedAt(),
        match.filesExpected(),
        match.fromAt(),
        match.toAt(),
        match.endedAt() != null && match.endedAt().isAfter(moment) ? match.endedAt() : moment,
        match.onlineUnits(),
        match.recordUnits(),
        match.bookedUnits(),
        match.counters());
  }

  private static Match counted(Match match, Counter counter) {
    Map<UUID, Long> counters = new HashMap<>(match.counters());
    counters.put(counter.key().priceId(), counter.units());
    return new Match(
        match.id(),
        match.ratingGroup(),
        match.chargingId(),
        match.openedAt(),
        match.filesExpected(),
        match.fromAt(),
        match.toAt(),
        match.endedAt(),
        match.onlineUnits(),
        match.recordUnits(),
        match.bookedUnits(),
        counters);
  }

  private static Instant earliest(List<Container> used) {
    return used.stream().map(Container::at).min(Comparator.naturalOrder()).orElseThrow();
  }

  private static Instant latest(List<Container> used) {
    return used.stream().map(Container::at).max(Comparator.naturalOrder()).orElseThrow();
  }

  private Map<UUID, BigDecimal> rated(Group group, List<Container> fresh, Match match, long due) {
    Instant at = ratedAt(latest(fresh));
    long last = fresh.stream().mapToLong(Container::sequence).max().orElseThrow();
    String ref = sessionId + ":" + group.code() + ":" + last;
    RatingGroup known = group.known().orElse(null);
    if (known == RatingGroup.ZERO_RATED) {
      free(group, fresh, match, due, ref);
      return Map.of();
    }
    Optional<Priced> priced = known == null ? Optional.empty() : priceOf(known, at);
    if (priced.isEmpty()) {
      unpaid(Unpaid.NO_PRICE, match, due, null, ref, at);
      return Map.of();
    }
    Situation situation = situation(known, at, priced.get(), match);
    return switch (RatingKernel.rate(new RatingInput(situation, due))) {
      case NoPrice _ -> throw new IllegalStateException("a price was given for group " + known);
      case Rated rated -> charged(group, fresh, match, priced.get(), rated, ref);
    };
  }

  private Map<UUID, BigDecimal> charged(
      Group group, List<Container> fresh, Match match, Priced priced, Rated rated, String ref) {
    matches.put(group.code(), counted(match, rated.counter()));
    rated
        .unfunded()
        .ifPresent(
            rest ->
                unpaid(
                    rest.reason() == Shortage.CAP ? Unpaid.CAP : Unpaid.FUNDS,
                    match,
                    rest.units(),
                    rest.listValue(),
                    ref,
                    latest(fresh)));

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
      return Map.of();
    }
    rated.counted().forEach(limit -> spent.put(limit.limit(), limit.net()));
    spent.values().removeIf(amount -> amount.signum() == 0);
    spent.forEach((bucket, used) -> change(bucket, used, ZERO));

    BigDecimal net = rated.net();
    BigDecimal gross = scene.account().isPrepaid() ? rated.fromWallet() : net;
    charges.add(
        charge(
            group,
            fresh,
            match,
            priced.plan(),
            priced.price().taxCategory(),
            ref,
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
    return spent;
  }

  private void free(Group group, List<Container> fresh, Match match, long due, String ref) {
    Optional<Plan> plan =
        itemsAt(latest(fresh)).stream()
            .map(item -> plans.apply(item.offeringVersionId()))
            .flatMap(Optional::stream)
            .filter(one -> !one.prices().isEmpty())
            .findFirst();
    if (plan.isEmpty()) {
      unpaid(Unpaid.NO_PRICE, match, due, null, ref, latest(fresh));
      return;
    }
    Price any = plan.get().prices().getFirst();
    charges.add(
        charge(
            group,
            fresh,
            match,
            plan.get(),
            any.taxCategory(),
            ref,
            due,
            0,
            0,
            ZERO,
            ZERO,
            new Explanation(plan.get().name(), ZERO, any.taxRate(), null, null, List.of())));
  }

  private Charge charge(
      Group group,
      List<Container> fresh,
      Match match,
      Plan plan,
      String taxCategory,
      String ref,
      long fromAllowance,
      long fromMoney,
      long billed,
      BigDecimal net,
      BigDecimal gross,
      Explanation explanation) {
    Instant end = latest(fresh);
    return new Charge(
        ids.get(),
        Charge.Source.SESSION,
        ref,
        match.id(),
        1,
        scene.account().id(),
        scene.line().id(),
        group.code(),
        earliest(fresh),
        end,
        BigDecimal.valueOf(fromAllowance + fromMoney),
        BigDecimal.valueOf(fromAllowance),
        BigDecimal.valueOf(fromMoney),
        BigDecimal.valueOf(billed),
        net,
        gross.subtract(net),
        gross,
        scene.account().currency(),
        plan.versionId(),
        taxCategory,
        scene.account().cycle().at(ratedAt(end)).days().start(),
        explanation,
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
      Unpaid reason, Match match, long units, BigDecimal value, String ref, Instant at) {
    unfunded.add(
        new Unfunded(
            ids.get(),
            reason,
            sessionId,
            match.id(),
            scene.account().id(),
            null,
            match.ratingGroup(),
            units,
            value,
            ref,
            at));
  }

  private GroupResult served(Group group) {
    RatingGroup known = group.known().orElse(null);
    if (known == RatingGroup.ZERO_RATED) {
      return new GroupResult(group.code(), Code.QUOTA_MANAGEMENT_NOT_APPLICABLE, null);
    }
    if (!group.asks()) {
      return new GroupResult(group.code(), Code.SUCCESS, null);
    }
    Optional<Priced> priced = known == null ? Optional.empty() : priceOf(known, now);
    if (priced.isEmpty()) {
      return new GroupResult(group.code(), Code.RATING_FAILED, null);
    }
    OptionalLong wanted =
        group.wanted() == null || group.wanted() == 0
            ? OptionalLong.empty()
            : OptionalLong.of(group.wanted());
    boolean isCounted = scene.session() != null && scene.session().isOpen();
    int others = scene.openSessions() - (isCounted ? 1 : 0);
    Situation situation = situation(known, now, priced.get(), matches.get(group.code()));
    return switch (QuotaPolicy.decide(new QuotaInput(situation, wanted, others))) {
      case Refusal _ -> new GroupResult(group.code(), Code.QUOTA_LIMIT_REACHED, null);
      case NoPrice _ -> new GroupResult(group.code(), Code.RATING_FAILED, null);
      case Grant grant -> granted(group, grant, priced.get());
    };
  }

  private GroupResult granted(Group group, Grant grant, Priced priced) {
    int seconds = LONGEST_VALIDITY;
    for (Hold hold : grant.holds()) {
      BigDecimal units = hold instanceof UnitHold one ? BigDecimal.valueOf(one.units()) : ZERO;
      BigDecimal money = hold instanceof MoneyHold one ? one.amount() : ZERO;
      BigDecimal amount = units.add(money);
      Reserved row =
          new Reserved(
              ids.get(),
              group.code(),
              hold.bucket(),
              units,
              money,
              money.signum() == 0 ? null : priced.rule().id());
      reserved.add(row);
      movements.add(Movement.held(row.id(), hold.bucket(), amount));
      change(hold.bucket(), ZERO, amount);
      long left = Duration.between(now, buckets.get(hold.bucket()).validTo()).toSeconds();
      seconds = (int) Math.max(1, Math.min(seconds, left));
    }
    validity = Math.min(validity, seconds);
    boolean mayPay =
        scene.account().isPrepaid() && grant.endedBy().filter(Shortage.FUNDS::equals).isPresent();
    return new GroupResult(
        group.code(),
        Code.SUCCESS,
        new Quota(
            grant.units(),
            grant.threshold(),
            seconds,
            grant.isLast(),
            mayPay ? report.client().redirectTo() : null));
  }

  private void change(UUID bucket, BigDecimal used, BigDecimal held) {
    buckets.computeIfPresent(bucket, (id, before) -> before.moved(used, held));
  }

  private Situation situation(RatingGroup group, Instant at, Priced priced, Match match) {
    long counted = match == null ? 0 : match.counters().getOrDefault(priced.rule().id(), 0L);
    Tariff tariff =
        new Tariff(priced.rule(), new Counter(new CounterKey(priced.rule().id()), counted));
    return new Situation(
        group,
        at,
        Optional.of(tariff),
        money(),
        buckets.values().stream()
            .filter(bucket -> bucket.kind() != Bucket.Kind.WALLET)
            .filter(bucket -> bucket.ratingGroups().contains(group.code()))
            .map(bucket -> view(bucket, group))
            .toList());
  }

  private Money money() {
    if (!scene.account().isPrepaid()) {
      return Money.BILL;
    }
    Bucket wallet =
        buckets.values().stream()
            .filter(bucket -> bucket.kind() == Bucket.Kind.WALLET)
            .findFirst()
            .orElseThrow();
    return new Wallet(wallet.id(), wallet.free());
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

  private Optional<Priced> priceOf(RatingGroup group, Instant at) {
    return itemsAt(at).stream()
        .map(item -> plans.apply(item.offeringVersionId()))
        .flatMap(Optional::stream)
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
        scene.line().items().stream()
            .filter(item -> item.isRunningAt(at))
            .sorted(Comparator.comparing(Item::role))
            .collect(Collectors.toCollection(ArrayList::new));
    if (items.isEmpty() || items.getFirst().role() != Line.Role.MAIN) {
      scene.line().items().stream()
          .filter(item -> item.role() == Line.Role.MAIN)
          .max(Comparator.comparing(Item::from))
          .ifPresent(item -> items.add(0, item));
    }
    return items;
  }
}
