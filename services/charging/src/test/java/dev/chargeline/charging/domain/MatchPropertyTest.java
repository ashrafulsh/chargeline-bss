package dev.chargeline.charging.domain;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.charging.domain.Line.Item;
import dev.chargeline.charging.domain.Line.Role;
import dev.chargeline.charging.domain.Plan.Price;
import dev.chargeline.charging.domain.Plan.PriceKind;
import dev.chargeline.charging.domain.SessionOutcome.Unfunded;
import dev.chargeline.charging.domain.SessionOutcome.Work;
import dev.chargeline.charging.domain.SessionScene.ServedLine;
import dev.chargeline.charging.domain.SessionScene.Session;
import dev.chargeline.charging.domain.UsageReport.Client;
import dev.chargeline.charging.domain.UsageReport.Container;
import dev.chargeline.charging.domain.UsageReport.Group;
import dev.chargeline.charging.domain.UsageReport.Kind;
import dev.chargeline.platform.core.CycleDay;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

class MatchPropertyTest {

  private static final int RUNS = 10_000;
  private static final long SEED = 20270105;
  private static final Instant START = Instant.parse("2027-01-05T10:00:00Z");
  private static final String ID = "4711";

  private record Piece(Instant start, Instant end, long units) {}

  private record Message(Instant arrives, int order, Runnable effect) {}

  private record Result(boolean isOnePathWhole, long used, long charged, List<Match> rows) {}

  private static class Rows {
    final Map<UUID, Match> all = new LinkedHashMap<>();
    final Map<UUID, UUID> pinned = new HashMap<>();
    long next;

    UUID id() {
      return new UUID(0, ++next);
    }

    void create(UUID session, Instant opened, boolean isAgain) {
      if (!isAgain) {
        pin(session, MatchRows.ofKnownSession(all.values(), opened), opened, opened);
      }
    }

    void use(UUID session, Instant at, boolean isMeasured, long units) {
      Match row = rowOf(session, at, isMeasured);
      all.put(row.id(), row.reported(at, at, units));
    }

    Match rowOf(UUID session, Instant at, boolean isMeasured) {
      if (!pinned.containsKey(session)) {
        pin(session, MatchRows.ofUnknownSession(all.values(), at, isMeasured), null, at);
      }
      return all.get(pinned.get(session));
    }

    void release(UUID session, Instant at) {
      UUID row = pinned.get(session);
      if (row != null) {
        all.compute(row, (id, match) -> match.endedBy(at));
      }
    }

    void record(Piece piece, boolean isFinal) {
      Match row =
          MatchRows.ofRecord(all.values(), piece.start(), piece.end(), isFinal)
              .orElseGet(() -> empty(piece.start()));
      all.put(row.id(), row.recorded(piece.start(), piece.end(), piece.units(), isFinal));
    }

    long charged() {
      return all.values().stream().mapToLong(Match::bookedUnits).sum();
    }

    Match empty(Instant at) {
      return Match.empty(id(), Match.Kind.SESSION, 10, ID, true, true, at);
    }

    private void pin(UUID session, Optional<Match> found, Instant opened, Instant at) {
      Match row = found.orElseGet(() -> empty(at)).takenBy(session, opened);
      all.put(row.id(), row);
      pinned.put(session, row.id());
    }
  }

  private static final class Turns extends Rows {
    private static final Instant LATER = START.plus(Duration.ofDays(60));
    private static final Plan PLAN =
        new Plan(
            UUID.randomUUID(),
            "TT",
            "Test",
            List.of(
                new Price(
                    PriceKind.USAGE,
                    10,
                    AllowanceUnit.BYTE,
                    new BigDecimal("0.001"),
                    new BigDecimal("0.0012"),
                    100L,
                    0L,
                    "STD",
                    new BigDecimal("0.2"))),
            List.of());

    private final Account account =
        new Account(
            id(),
            id(),
            Account.Kind.POSTPAID,
            "EUR",
            new Cycle(new CycleDay(1, null, null), ZoneId.of("Europe/Berlin")),
            BigDecimal.TEN,
            1,
            null,
            1);
    private final ServedLine line =
        new ServedLine(
            id(),
            true,
            false,
            false,
            List.of(new Item(id(), Role.MAIN, PLAN.versionId(), Instant.EPOCH, null)));
    private final Map<UUID, Session> sessions = new HashMap<>();
    private long charged;

    @Override
    void create(UUID session, Instant opened, boolean isAgain) {
      take(session, Kind.CREATE, opened, isAgain, new Group(10, true, null, List.of()));
    }

    @Override
    void use(UUID session, Instant at, boolean isMeasured, long units) {
      long sequence = sequence(session);
      Container used = new Container(sequence, units, at, isMeasured);
      take(session, Kind.UPDATE, at, false, new Group(10, false, null, List.of(used)));
    }

    @Override
    void release(UUID session, Instant at) {
      take(session, Kind.RELEASE, at, false);
    }

    @Override
    void record(Piece piece, boolean isFinal) {
      apply(
          new RecordTurn(version -> Optional.of(PLAN), LATER, this::id)
              .book(
                  scene(null),
                  new UsageRecord(
                      id().toString(),
                      line.id(),
                      ID,
                      Match.Kind.SESSION,
                      10,
                      piece.units(),
                      piece.start(),
                      piece.end(),
                      isFinal))
              .work());
    }

    @Override
    long charged() {
      return charged;
    }

    private long sequence(UUID session) {
      return sessions.containsKey(session) ? sessions.get(session).lastSequence() + 1 : 1;
    }

    private void take(UUID session, Kind kind, Instant sent, boolean isAgain, Group... groups) {
      UsageReport report =
          new UsageReport(
              kind,
              kind == Kind.CREATE ? null : session,
              new Client("smf", true, null),
              "imsi-1",
              sequence(session),
              sent,
              isAgain,
              ID,
              null,
              List.of(groups),
              Set.of());
      Iterator<UUID> first = List.of(session).iterator();
      SessionOutcome outcome =
          SessionTurn.of(
              scene(session),
              report,
              report.identity().orElse(null),
              version -> Optional.of(PLAN),
              LATER,
              () -> kind == Kind.CREATE && first.hasNext() ? first.next() : id());
      assertThat(outcome.verdict().session()).isEqualTo(session);
      sessions.put(session, outcome.work().session());
      apply(outcome.work());
    }

    private SessionScene scene(UUID session) {
      return new SessionScene(
          account,
          0,
          line,
          sessions.get(session),
          null,
          List.of(),
          List.of(),
          List.of(),
          Set.of(),
          all.values().stream()
              .filter(row -> session != null && session.equals(row.liveSession()))
              .toList(),
          all.values().stream()
              .filter(row -> session == null || row.liveSession() == null)
              .toList(),
          List.of(),
          false);
    }

    private void apply(Work work) {
      work.matches().forEach(row -> all.put(row.id(), row));
      charged += work.charges().stream().mapToLong(one -> one.units().longValueExact()).sum();
      charged += work.unfunded().stream().mapToLong(Unfunded::units).sum();
    }
  }

  private static final class ByTheTimeOfEachReport extends Rows {
    @Override
    Match rowOf(UUID session, Instant at, boolean isMeasured) {
      return nearest(at);
    }

    @Override
    void record(Piece piece, boolean isFinal) {
      Match row = nearest(piece.start());
      all.put(row.id(), row.recorded(piece.start(), piece.end(), piece.units(), isFinal));
    }

    private Match nearest(Instant at) {
      return all.values().stream()
          .min(Comparator.comparing(row -> Duration.between(row.fromAt(), at).abs()))
          .orElseGet(() -> empty(at));
    }
  }

  private static final class ChargesNothing extends Rows {
    @Override
    long charged() {
      return 0;
    }
  }

  @Test
  void whatWasUsedIsChargedOnceWhenAnIdStaysAwayForTwoDays() {
    List<Integer> wrong = wrongRuns(Turns::new, false);

    assertThat(wrong).as("runs of seed " + SEED).isEmpty();
  }

  @Test
  void anIdThatComesBackSoonIsAlmostAlwaysChargedOnce() {
    List<Integer> wrong = wrongRuns(Turns::new, true);

    assertThat(wrong)
        .as("runs of seed " + SEED + " that differ: " + wrong)
        .hasSizeLessThanOrEqualTo(RUNS / 1000);
  }

  @Test
  void rulesThatAreWrongAreFound() {
    assertThat(wrongRuns(ChargesNothing::new, false)).hasSizeGreaterThan(RUNS / 2);
    assertThat(wrongRuns(ByTheTimeOfEachReport::new, true)).hasSizeGreaterThan(RUNS / 100);
  }

  private static List<Integer> wrongRuns(Supplier<Rows> rule, boolean isBackSoon) {
    List<Integer> wrong = new ArrayList<>();
    int judged = 0;
    for (int run = 0; run < RUNS; run++) {
      Result result = play(new Random(SEED + run), rule.get(), isBackSoon);
      for (Match row : result.rows()) {
        assertThat(row.bookedUnits()).isEqualTo(Math.max(row.onlineUnits(), row.recordUnits()));
      }
      if (result.isOnePathWhole()) {
        judged++;
        if (result.charged() != result.used()) {
          wrong.add(run);
        }
      }
    }
    assertThat(judged).isGreaterThan(RUNS / 2);
    return wrong;
  }

  private static Result play(Random random, Rows rows, boolean isBackSoon) {
    boolean isOnePathWhole = true;
    List<Message> messages = new ArrayList<>();
    Instant start = START;
    long used = 0;
    for (int session = 1 + random.nextInt(3); session > 0; session--) {
      List<Piece> pieces = pieces(random, start);
      used += pieces.stream().mapToLong(Piece::units).sum();
      int whole = random.nextInt(8);
      boolean isLiveWhole = whole > 3;
      boolean areFilesWhole = whole > 0 && whole != 5 && whole != 6;
      isOnePathWhole &= isLiveWhole || areFilesWhole;
      live(random, rows, pieces, isLiveWhole, isBackSoon, messages);
      files(random, rows, pieces, areFilesWhole, messages);
      Duration away =
          isBackSoon
              ? Duration.ofSeconds(random.nextLong(2, 4200))
              : Duration.ofHours(random.nextLong(48, 100));
      start = pieces.getLast().end().plus(away);
    }
    messages.sort(Comparator.comparing(Message::arrives).thenComparing(Message::order));
    messages.forEach(message -> message.effect().run());
    return new Result(isOnePathWhole, used, rows.charged(), List.copyOf(rows.all.values()));
  }

  private static List<Piece> pieces(Random random, Instant start) {
    List<Piece> pieces = new ArrayList<>();
    Instant from = start;
    for (int part = 1 + random.nextInt(5); part > 0; part--) {
      Instant to = from.plusSeconds(random.nextLong(10, 7200));
      pieces.add(new Piece(from, to, random.nextLong(1, 1000)));
      from = to;
    }
    return pieces;
  }

  private static void live(
      Random random,
      Rows rows,
      List<Piece> pieces,
      boolean isWhole,
      boolean isBackSoon,
      List<Message> messages) {
    UUID session = rows.id();
    Instant opened = pieces.getFirst().start().plusMillis(random.nextLong(0, 5000));
    if (opened.isAfter(pieces.getFirst().end())) {
      opened = pieces.getFirst().end();
    }
    Instant arrived = opened;
    boolean isLost = !isBackSoon && random.nextInt(3) == 0;
    boolean isSentAgain = isLost && random.nextInt(5) > 0;
    if (!isLost || isSentAgain) {
      Instant sent = opened;
      arrived = opened.plus(isLost ? late(random) : Duration.ZERO);
      messages.add(
          new Message(arrived, messages.size(), () -> rows.create(session, sent, isSentAgain)));
    }
    boolean isMeasured = isBackSoon || random.nextInt(4) > 0;
    for (Piece piece : pieces) {
      Instant at = piece.end().plusMillis(random.nextLong(0, 2000));
      Instant sent =
          latest(
              arrived, at.plus(isBackSoon || random.nextBoolean() ? Duration.ZERO : late(random)));
      Instant reported = isMeasured ? at : sent;
      arrived = sent;
      if (isWhole || random.nextInt(4) > 0) {
        messages.add(
            new Message(
                sent,
                messages.size(),
                () -> rows.use(session, reported, isMeasured, piece.units())));
      }
      if (piece == pieces.getLast()) {
        messages.add(new Message(sent, messages.size(), () -> rows.release(session, reported)));
      }
    }
  }

  private static void files(
      Random random, Rows rows, List<Piece> pieces, boolean isWhole, List<Message> messages) {
    for (Piece piece : pieces) {
      if (isWhole || random.nextInt(4) > 0) {
        Instant arrives = piece.end().plusSeconds(random.nextLong(0, 72 * 3600));
        messages.add(
            new Message(
                arrives, messages.size(), () -> rows.record(piece, piece == pieces.getLast())));
      }
    }
  }

  private static Duration late(Random random) {
    return Duration.ofSeconds(random.nextLong(0, 6 * 3600));
  }

  private static Instant latest(Instant one, Instant other) {
    return one.isAfter(other) ? one : other;
  }
}
