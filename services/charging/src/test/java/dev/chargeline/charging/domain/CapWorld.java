package dev.chargeline.charging.domain;

import static java.math.BigDecimal.ZERO;

import dev.chargeline.charging.domain.Line.Item;
import dev.chargeline.charging.domain.Line.Role;
import dev.chargeline.charging.domain.Plan.Price;
import dev.chargeline.charging.domain.Plan.PriceKind;
import dev.chargeline.charging.domain.SessionOutcome.Work;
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
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

final class CapWorld {

  static final long STEP = 102_400;
  private static final Instant NOW = Instant.parse("2027-01-05T10:00:00Z");
  private static final Instant END = Instant.parse("2027-01-31T23:00:00Z");

  private final Account account;
  private final Plan plan =
      new Plan(
          UUID.randomUUID(),
          "TT",
          "Test",
          List.of(
              new Price(
                  PriceKind.USAGE,
                  20,
                  AllowanceUnit.BYTE,
                  new BigDecimal("0.002"),
                  new BigDecimal("0.0024"),
                  STEP,
                  0L,
                  "STD",
                  new BigDecimal("0.2"))),
          List.of());
  private final ServedLine line =
      new ServedLine(
          UUID.randomUUID(),
          true,
          false,
          false,
          List.of(new Item(UUID.randomUUID(), Role.MAIN, plan.versionId(), Instant.EPOCH, null)));
  private final Map<Bucket.Kind, Bucket> buckets = new LinkedHashMap<>();
  private final Map<UUID, Match> rows = new LinkedHashMap<>();
  private final Map<UUID, Session> sessions = new HashMap<>();
  private List<CapPolicy> policies = List.of();

  CapWorld() {
    this(Account.Kind.POSTPAID);
  }

  CapWorld(Account.Kind kind) {
    account =
        new Account(
            UUID.randomUUID(),
            UUID.randomUUID(),
            kind,
            "EUR",
            new Cycle(new CycleDay(1, null, null), ZoneId.of("Europe/Berlin")),
            BigDecimal.valueOf(200),
            1,
            null,
            1);
  }

  CapWorld with(Bucket.Kind kind, String granted, String used, Instant liftedAt) {
    boolean isCap = kind == Bucket.Kind.CAP;
    buckets.put(
        kind,
        new Bucket(
            UUID.randomUUID(),
            account.id(),
            null,
            kind,
            kind == Bucket.Kind.ALLOWANCE ? Bucket.Unit.BYTE : Bucket.Unit.MONEY,
            liftedAt,
            List.of(20),
            new BigDecimal(granted),
            new BigDecimal(used),
            ZERO,
            10,
            Instant.EPOCH,
            END,
            Bucket.Source.ACCOUNT,
            isCap ? account.id() + ":2027-01-01:ROAMING" : "",
            isCap ? new BigDecimal("0.8") : null,
            isCap ? BigDecimal.valueOf(100) : null));
    return this;
  }

  CapWorld whereRoamingNeedsACap() {
    policies =
        List.of(
            new CapPolicy(
                "ROAMING",
                List.of(20),
                BigDecimal.valueOf(50),
                new BigDecimal("0.8"),
                BigDecimal.valueOf(100)));
    return this;
  }

  Bucket bucket(Bucket.Kind kind) {
    return buckets.get(kind);
  }

  Work reports(long units) {
    return reports(UUID.randomUUID().toString(), units);
  }

  Work reports(String chargingId, long units) {
    UsageRecord record =
        new UsageRecord(
            UUID.randomUUID().toString(),
            line.id(),
            chargingId,
            Match.Kind.SESSION,
            20,
            units,
            NOW.minusSeconds(60),
            NOW,
            false);
    return applied(
        new RecordTurn(this::plan, NOW, UUID::randomUUID)
            .book(scene(null, chargingId), record)
            .work());
  }

  Work uses(UUID session, long sequence, long units) {
    UsageReport report =
        new UsageReport(
            Kind.UPDATE,
            session,
            new Client("smf", true, null),
            "imsi-1",
            sequence,
            NOW,
            false,
            session.toString(),
            null,
            List.of(new Group(20, false, null, List.of(new Container(sequence, units, NOW, true)))),
            Set.of());
    Work work =
        SessionTurn.of(
                scene(session, session.toString()),
                report,
                report.identity().orElse(null),
                this::plan,
                NOW,
                UUID::randomUUID)
            .work();
    sessions.put(session, work.session());
    return applied(work);
  }

  private Work applied(Work work) {
    work.matches().forEach(row -> rows.put(row.id(), row));
    work.movements()
        .forEach(
            one ->
                buckets.replaceAll(
                    (kind, bucket) ->
                        bucket.id().equals(one.bucketId())
                            ? bucket.moved(one.used(), one.reserved())
                            : bucket));
    return work;
  }

  Verdict asks() {
    UsageReport report =
        new UsageReport(
            Kind.CREATE,
            null,
            new Client("smf", true, null),
            "imsi-1",
            1,
            NOW,
            false,
            "1",
            null,
            List.of(new Group(20, true, null, List.of())),
            Set.of());
    return SessionTurn.of(
            scene(null, "1"),
            report,
            report.identity().orElse(null),
            this::plan,
            NOW,
            UUID::randomUUID)
        .verdict();
  }

  private Optional<Plan> plan(UUID version) {
    return Optional.of(plan).filter(one -> one.versionId().equals(version));
  }

  private SessionScene scene(UUID session, String chargingId) {
    return new SessionScene(
        account,
        0,
        line,
        sessions.get(session),
        null,
        List.copyOf(buckets.values()),
        policies,
        List.of(),
        Set.of(),
        rows.values().stream()
            .filter(row -> session != null && session.equals(row.liveSession()))
            .toList(),
        rows.values().stream()
            .filter(row -> row.liveSession() == null)
            .filter(row -> chargingId.equals(row.chargingId()))
            .toList(),
        List.of(),
        false);
  }
}
