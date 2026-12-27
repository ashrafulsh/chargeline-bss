package dev.chargeline.charging.domain;

import static java.math.BigDecimal.ZERO;

import dev.chargeline.charging.domain.Booking.Booked;
import dev.chargeline.charging.domain.Booking.Priced;
import dev.chargeline.charging.domain.Booking.Usage;
import dev.chargeline.charging.domain.SessionOutcome.Done;
import dev.chargeline.charging.domain.SessionOutcome.End;
import dev.chargeline.charging.domain.SessionOutcome.Ended;
import dev.chargeline.charging.domain.SessionOutcome.Reserved;
import dev.chargeline.charging.domain.SessionOutcome.Unpaid;
import dev.chargeline.charging.domain.SessionOutcome.Work;
import dev.chargeline.charging.domain.SessionScene.Earlier;
import dev.chargeline.charging.domain.SessionScene.Held;
import dev.chargeline.charging.domain.SessionScene.Operation;
import dev.chargeline.charging.domain.SessionScene.Place;
import dev.chargeline.charging.domain.SessionScene.Session;
import dev.chargeline.charging.domain.SessionScene.State;
import dev.chargeline.charging.domain.UsageReport.Anomaly;
import dev.chargeline.charging.domain.UsageReport.Container;
import dev.chargeline.charging.domain.UsageReport.Group;
import dev.chargeline.charging.domain.UsageReport.Identity;
import dev.chargeline.charging.domain.UsageReport.Kind;
import dev.chargeline.charging.domain.Verdict.Code;
import dev.chargeline.charging.domain.Verdict.GroupResult;
import dev.chargeline.charging.domain.Verdict.Quota;
import dev.chargeline.charging.domain.Verdict.Result;
import dev.chargeline.rating.Grant;
import dev.chargeline.rating.Hold;
import dev.chargeline.rating.MoneyHold;
import dev.chargeline.rating.NoPrice;
import dev.chargeline.rating.QuotaInput;
import dev.chargeline.rating.QuotaPolicy;
import dev.chargeline.rating.RatingGroup;
import dev.chargeline.rating.Refusal;
import dev.chargeline.rating.Shortage;
import dev.chargeline.rating.Situation;
import dev.chargeline.rating.UnitHold;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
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

public final class SessionTurn {

  private static final int LONGEST_VALIDITY = 3600;
  private static final Duration GRACE = Duration.ofSeconds(300);
  private static final Duration SAME_CREATE = Duration.ofMinutes(10);
  private static final Duration SAME_EVENT = Duration.ofSeconds(60);
  private static final Set<Code> NOT_SERVED =
      EnumSet.of(Code.QUOTA_LIMIT_REACHED, Code.RATING_FAILED);

  private final SessionScene scene;
  private final UsageReport report;
  private final Identity identity;
  private final Instant now;
  private final Supplier<UUID> ids;
  private final UUID sessionId;
  private final Set<Anomaly> anomalies = EnumSet.noneOf(Anomaly.class);
  private final Booking booking;
  private final List<Held> held;
  private final Map<Integer, Match> matches = new LinkedHashMap<>();
  private final List<Ended> ended = new ArrayList<>();
  private final List<Reserved> reserved = new ArrayList<>();
  private final List<Movement> movements = new ArrayList<>();
  private final List<Place> containers = new ArrayList<>();
  private int validity = LONGEST_VALIDITY;

  private SessionTurn(
      SessionScene scene,
      UsageReport report,
      Identity identity,
      Function<UUID, Optional<Plan>> plans,
      Instant now,
      Supplier<UUID> ids) {
    this.scene = scene;
    this.report = report;
    this.identity = identity;
    this.booking = new Booking(scene, plans, now, ids);
    this.now = now;
    this.ids = ids;
    this.sessionId = report.session() == null ? ids.get() : report.session();
    this.held = new ArrayList<>(scene.held());
    scene.matches().forEach(match -> matches.put(match.ratingGroup(), match));
    anomalies.addAll(report.anomalies());
  }

  public static SessionOutcome of(
      SessionScene scene,
      UsageReport report,
      Identity identity,
      Function<UUID, Optional<Plan>> plans,
      Instant now,
      Supplier<UUID> ids) {
    return new SessionTurn(scene, report, identity, plans, now, ids).taken();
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
    Optional<Verdict> first = firstAnswer();
    if (first.isPresent()) {
      return new SessionOutcome(first.get(), true, Set.of(), null);
    }
    if (before == null
        && report.kind() != Kind.EVENT
        && report.chargingId() == null
        && report.client().filesToo()) {
      return refused(Result.INCOMPLETE, Anomaly.NO_CHARGING_ID);
    }
    noteWhatIsOdd();

    freeWhatComesBack();
    report.groups().forEach(this::settle);
    if (report.kind() == Kind.EVENT) {
      return scene.line().barred()
          ? finished(State.RELEASED, Result.REJECTED, List.of())
          : finished(
              State.RELEASED, Result.OPENED, report.groups().stream().map(this::debited).toList());
    }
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

  private Optional<Verdict> firstAnswer() {
    return scene.earlier().stream()
        .filter(
            earlier -> report.kind() == Kind.EVENT ? isSameEvent(earlier) : isSameCreate(earlier))
        .map(Earlier::verdict)
        .findFirst();
  }

  private boolean isSameCreate(Earlier earlier) {
    return earlier.untouched()
        && (earlier.sentAt().equals(identity.sentAt())
            || isRetryOf(earlier)
                && report.chargingId() != null
                && !earlier.openedAt().isBefore(now.minus(SAME_CREATE)));
  }

  private boolean isRetryOf(Earlier earlier) {
    return report.repeated() || earlier.repeated() && identity.sentAt().isBefore(earlier.sentAt());
  }

  private boolean isSameEvent(Earlier earlier) {
    return earlier.sentAt().equals(identity.sentAt())
        || isRetryOf(earlier)
            && identity.proof() != null
            && identity.proof().equals(earlier.proof())
            && !earlier.openedAt().isBefore(now.minus(SAME_EVENT));
  }

  private GroupResult debited(Group group) {
    Code code =
        booking.unfunded().stream()
            .filter(rest -> rest.ratingGroup() == group.code())
            .map(
                rest ->
                    rest.reason() == Unpaid.NO_PRICE
                        ? Code.RATING_FAILED
                        : Code.QUOTA_LIMIT_REACHED)
            .findFirst()
            .orElse(
                group.code() == RatingGroup.ZERO_RATED.code()
                    ? Code.QUOTA_MANAGEMENT_NOT_APPLICABLE
                    : Code.SUCCESS);
    return new GroupResult(group.code(), code, null);
  }

  private State stateNow() {
    if (scene.session() != null && !scene.session().isOpen()) {
      return scene.session().state();
    }
    return scene.line().ended() ? State.ABORTED : State.OPEN;
  }

  private void noteWhatIsOdd() {
    Session before = scene.session();
    if (before == null) {
      switch (report.kind()) {
        case CREATE -> {
          if (scene.chargingIdUsed()) {
            anomalies.add(Anomaly.CHARGING_ID_REUSED);
          }
        }
        case EVENT -> {
          if (report.repeated()) {
            anomalies.add(Anomaly.RETRY_NOT_PROVEN);
          }
        }
        case UPDATE, RELEASE -> anomalies.add(Anomaly.UNKNOWN_SESSION);
      }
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
      matches.replaceAll((group, match) -> match.endedBy(report.endOf(group)));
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
        session.state() == State.ABORTED ? whyStopped() : null,
        opened,
        ended,
        reserved,
        movements,
        matches.values().stream().filter(match -> !scene.matches().contains(match)).toList(),
        containers,
        booking.charges(),
        booking.unfunded(),
        booking.crossings(),
        operation,
        scene.session() == null ? identity : null);
  }

  private Notice whyStopped() {
    return scene.line().ended() ? Notice.LINE_ENDED : Notice.LINE_BARRED;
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
        .forEach(one -> booking.change(one.bucketId(), ZERO, one.amount().negate()));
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
    movements.addAll(booking.paidDirectly(spent));
  }

  private Map<UUID, BigDecimal> booked(Group group, List<Container> fresh) {
    if (!matches.containsKey(group.code())) {
      Optional<Match> row = rowFor(group.code(), fresh);
      if (row.isEmpty()) {
        return Map.of();
      }
      matches.put(group.code(), row.get());
    }
    Map<UUID, BigDecimal> spent = new LinkedHashMap<>();
    for (List<Container> part : byPeriod(fresh)) {
      bookedPart(group, part).forEach((bucket, used) -> spent.merge(bucket, used, BigDecimal::add));
    }
    return spent;
  }

  private Optional<Match> rowFor(int group, List<Container> fresh) {
    Instant opened = knownSince();
    if (opened == null && fresh.isEmpty()) {
      return Optional.empty();
    }
    boolean isEvent = report.kind() == Kind.EVENT;
    Container first = fresh.stream().min(Comparator.comparing(Container::at)).orElse(null);
    Instant at = opened == null ? first.at() : opened;
    boolean isTimeKnown = !isEvent || first.timed() || !report.repeated();
    List<Match> rows =
        report.client().filesToo()
            ? scene.candidates().stream().filter(row -> row.ratingGroup() == group).toList()
            : List.of();
    Optional<Match> found =
        isEvent
            ? MatchRows.ofEvent(rows, chargingId(), at, isTimeKnown)
            : opened == null
                ? MatchRows.ofUnknownSession(rows, at, first.timed())
                : MatchRows.ofKnownSession(rows, opened);
    Match row =
        found.orElseGet(
            () ->
                Match.empty(
                    ids.get(),
                    isEvent ? Match.Kind.EVENT : Match.Kind.SESSION,
                    group,
                    chargingId(),
                    report.client().filesToo(),
                    isTimeKnown,
                    at));
    return Optional.of(row.takenBy(sessionId, opened));
  }

  private Collection<List<Container>> byPeriod(List<Container> fresh) {
    return fresh.stream()
        .collect(
            Collectors.groupingBy(
                one -> scene.account().cycle().at(booking.ratedAt(one.at())).start(),
                TreeMap::new,
                Collectors.toList()))
        .values();
  }

  private Map<UUID, BigDecimal> bookedPart(Group group, List<Container> part) {
    Match before = matches.get(group.code());
    long units = part.stream().mapToLong(Container::units).reduce(0, Math::addExact);
    long last = part.stream().mapToLong(Container::sequence).max().orElseThrow();
    Usage usage =
        new Usage(
            sessionId,
            report.kind() == Kind.EVENT ? Charge.Source.EVENT : Charge.Source.SESSION,
            sessionId + ":" + group.code() + ":" + last,
            group.code(),
            earliest(part),
            latest(part),
            before.bookedUnits());
    Booked booked = booking.book(usage, before.reported(usage.from(), usage.to(), units));
    matches.put(group.code(), booked.match());
    return booked.spent();
  }

  private static Instant earliest(List<Container> used) {
    return used.stream().map(Container::at).min(Comparator.naturalOrder()).orElseThrow();
  }

  private static Instant latest(List<Container> used) {
    return used.stream().map(Container::at).max(Comparator.naturalOrder()).orElseThrow();
  }

  private GroupResult served(Group group) {
    RatingGroup known = group.known().orElse(null);
    if (known == RatingGroup.ZERO_RATED) {
      return new GroupResult(group.code(), Code.QUOTA_MANAGEMENT_NOT_APPLICABLE, null);
    }
    if (!group.asks()) {
      return new GroupResult(group.code(), Code.SUCCESS, null);
    }
    Optional<Priced> priced = known == null ? Optional.empty() : booking.priceOf(known, now);
    if (priced.isEmpty()) {
      return new GroupResult(group.code(), Code.RATING_FAILED, null);
    }
    if (!scene.isCapped(group.code(), now)) {
      return new GroupResult(group.code(), Code.QUOTA_LIMIT_REACHED, null);
    }
    OptionalLong wanted =
        group.wanted() == null || group.wanted() == 0
            ? OptionalLong.empty()
            : OptionalLong.of(group.wanted());
    boolean isCounted = scene.session() != null && scene.session().isOpen();
    int others = scene.openSessions() - (isCounted ? 1 : 0);
    Situation situation = booking.situation(known, now, priced.get(), matches.get(group.code()));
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
      booking.change(hold.bucket(), ZERO, amount);
      long left = Duration.between(now, booking.bucket(hold.bucket()).validTo()).toSeconds();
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
}
