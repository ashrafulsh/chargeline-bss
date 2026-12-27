package dev.chargeline.charging.domain;

import static java.math.BigDecimal.ZERO;
import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.charging.domain.Line.Item;
import dev.chargeline.charging.domain.Line.Role;
import dev.chargeline.charging.domain.Plan.Price;
import dev.chargeline.charging.domain.Plan.PriceKind;
import dev.chargeline.charging.domain.SessionOutcome.Work;
import dev.chargeline.charging.domain.SessionScene.Held;
import dev.chargeline.charging.domain.SessionScene.Operation;
import dev.chargeline.charging.domain.SessionScene.Place;
import dev.chargeline.charging.domain.SessionScene.ServedLine;
import dev.chargeline.charging.domain.SessionScene.Session;
import dev.chargeline.charging.domain.UsageReport.Client;
import dev.chargeline.charging.domain.UsageReport.Container;
import dev.chargeline.charging.domain.UsageReport.Group;
import dev.chargeline.charging.domain.UsageReport.Kind;
import dev.chargeline.platform.core.CycleDay;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class ReservationLeakTest {

  private static final long SEED = 20270105;
  private static final int RUNS = 10_000;
  private static final Instant START = Instant.parse("2027-01-05T10:00:00Z");
  private static final Instant END = Instant.parse("2027-01-31T23:00:00Z");
  private static final List<Integer> GROUPS = List.of(10, 20, 30);

  private final Random random = new Random(SEED);

  private final class World {
    private final boolean prepaid = random.nextBoolean();
    private final Account account =
        new Account(
            id(),
            id(),
            prepaid ? Account.Kind.PREPAID : Account.Kind.POSTPAID,
            "EUR",
            new Cycle(new CycleDay(1, null, null), ZoneId.of("Europe/Berlin")),
            prepaid ? null : BigDecimal.TEN,
            1,
            null,
            1);
    private final Plan plan =
        new Plan(
            id(),
            "TT",
            "Test",
            List.of(
                usage(10, AllowanceUnit.BYTE, "0.001", "0.0012", 102_400, 0),
                usage(20, AllowanceUnit.BYTE, "0.002", "0.0024", 102_400, 0),
                usage(30, AllowanceUnit.SECOND, "0.045", "0.054", 30, 60)),
            List.of());
    private final ServedLine line =
        new ServedLine(
            id(),
            true,
            false,
            false,
            List.of(new Item(id(), Role.MAIN, plan.versionId(), Instant.EPOCH, null)));
    private final Map<UUID, Bucket> buckets = new HashMap<>();
    private final Set<Place> containers = new HashSet<>();
    private final Map<UUID, Held> held = new HashMap<>();
    private final Map<UUID, Match> matches = new HashMap<>();
    private Session session;
    private int openSessions;
    private long reported;
    private long booked;

    private World() {
      add(Bucket.Kind.ALLOWANCE, Bucket.Unit.BYTE, List.of(10), random.nextLong(40L << 20));
      add(Bucket.Kind.ALLOWANCE, Bucket.Unit.BYTE, List.of(10, 20), random.nextLong(9L << 20));
      if (prepaid) {
        add(Bucket.Kind.WALLET, Bucket.Unit.MONEY, GROUPS, random.nextLong(3));
      } else {
        add(Bucket.Kind.CREDIT, Bucket.Unit.MONEY, GROUPS, 1);
        add(Bucket.Kind.CAP, Bucket.Unit.MONEY, List.of(20), random.nextLong(2));
      }
    }

    private void add(Bucket.Kind kind, Bucket.Unit unit, List<Integer> groups, long granted) {
      UUID id = id();
      buckets.put(
          id,
          new Bucket(
              id,
              account.id(),
              kind == Bucket.Kind.ALLOWANCE && random.nextBoolean() ? line.id() : null,
              kind,
              unit,
              null,
              groups,
              BigDecimal.valueOf(granted),
              ZERO,
              ZERO,
              10,
              Instant.EPOCH,
              END,
              Bucket.Source.ACCOUNT,
              ""));
    }

    private Verdict take(UsageReport report, Operation known) {
      SessionScene scene =
          new SessionScene(
              account,
              openSessions,
              line,
              session,
              known,
              List.copyOf(buckets.values()),
              List.of(),
              List.copyOf(held.values()),
              Set.copyOf(containers),
              List.copyOf(matches.values()),
              List.of(),
              List.of(),
              false);
      SessionOutcome outcome =
          SessionTurn.of(
              scene,
              report,
              report.identity().orElse(null),
              version -> Optional.of(plan).filter(one -> one.versionId().equals(version)),
              START,
              ReservationLeakTest::id);
      if (outcome.work() != null) {
        apply(outcome.work());
        report.groups().stream()
            .flatMap(group -> group.used().stream())
            .forEach(used -> reported += used.units());
      }
      return outcome.verdict();
    }

    private void apply(Work work) {
      session = work.session();
      openSessions += work.opened();
      work.ended().forEach(one -> assertThat(held.remove(one.id())).isNotNull());
      work.reserved()
          .forEach(
              one ->
                  held.put(
                      one.id(),
                      new Held(
                          one.id(),
                          one.ratingGroup(),
                          one.bucketId(),
                          one.units().add(one.money()))));
      work.movements()
          .forEach(
              one ->
                  buckets.computeIfPresent(
                      one.bucketId(), (id, bucket) -> bucket.moved(one.used(), one.reserved())));
      work.matches().forEach(one -> matches.put(one.id(), one));
      work.containers().forEach(one -> assertThat(containers.add(one)).isTrue());
      work.charges().forEach(one -> booked += one.units().longValueExact());
      work.unfunded().forEach(one -> booked += one.units());
    }

    private void isSound() {
      Map<UUID, BigDecimal> reserved =
          held.values().stream()
              .collect(
                  Collectors.groupingBy(
                      Held::bucketId, Collectors.reducing(ZERO, Held::amount, BigDecimal::add)));
      for (Bucket bucket : buckets.values()) {
        assertThat(bucket.reserved())
            .isEqualByComparingTo(reserved.getOrDefault(bucket.id(), ZERO));
        assertThat(bucket.used()).isNotNegative();
        if (bucket.kind() != Bucket.Kind.CREDIT) {
          assertThat(bucket.free()).isNotNegative();
        }
      }
      assertThat(booked).isEqualTo(reported);
      assertThat(openSessions).isEqualTo(session != null && session.isOpen() ? 1 : 0);
    }
  }

  @Test
  void aSessionThatEndedHoldsNothing() {
    int granted = 0;
    for (int run = 0; run < RUNS; run++) {
      World world = new World();
      Verdict first = world.take(report(Kind.CREATE, null, 1, Map.of()), null);
      world.isSound();
      if (first.session() == null) {
        assertThat(world.held).isEmpty();
        continue;
      }
      Map<Integer, Long> quota = new HashMap<>(quota(first));
      long sequence = 1;
      for (int call = random.nextInt(6); call > 0; call--) {
        sequence += 1 + random.nextInt(2);
        Verdict next = world.take(report(Kind.UPDATE, first.session(), sequence, quota), null);
        quota.putAll(quota(next));
        granted += next.groups().size();
        world.isSound();
      }
      world.take(report(Kind.RELEASE, first.session(), sequence + 1, quota), null);

      world.isSound();
      assertThat(world.held).as("run " + run + " of seed " + SEED).isEmpty();
    }
    assertThat(granted).isGreaterThan(RUNS);
  }

  private static Map<Integer, Long> quota(Verdict verdict) {
    return verdict.groups().stream()
        .filter(group -> group.quota() != null)
        .collect(
            Collectors.toMap(Verdict.GroupResult::ratingGroup, group -> group.quota().units()));
  }

  private UsageReport report(Kind kind, UUID session, long sequence, Map<Integer, Long> quota) {
    List<Group> groups = new ArrayList<>();
    for (int code : GROUPS) {
      if (random.nextInt(3) == 0 && kind != Kind.CREATE) {
        continue;
      }
      List<Container> used = new ArrayList<>();
      if (kind != Kind.CREATE) {
        for (int part = random.nextInt(3); part > 0; part--) {
          long most = quota.getOrDefault(code, 1L) * 11 / 10 + 1;
          used.add(new Container(sequence * 10 + part, random.nextLong(most), START, true));
        }
      }
      Long wanted = random.nextBoolean() ? null : random.nextLong(1, 20L << 20);
      groups.add(new Group(code, kind != Kind.RELEASE && random.nextInt(4) > 0, wanted, used));
    }
    return new UsageReport(
        kind,
        session,
        new Client("smf", true, null),
        "imsi-1",
        sequence,
        START,
        false,
        "1",
        null,
        groups,
        EnumSet.noneOf(UsageReport.Anomaly.class));
  }

  private static Price usage(
      int group, AllowanceUnit unit, String net, String gross, long step, long minimum) {
    return new Price(
        PriceKind.USAGE,
        group,
        unit,
        new BigDecimal(net),
        new BigDecimal(gross),
        step,
        minimum,
        "STD",
        new BigDecimal("0.2"));
  }

  private static UUID id() {
    return UUID.randomUUID();
  }
}
