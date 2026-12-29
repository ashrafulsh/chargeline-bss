package dev.chargeline.charging.application;

import dev.chargeline.charging.domain.Account;
import dev.chargeline.charging.domain.Bucket;
import dev.chargeline.charging.domain.Crossing;
import dev.chargeline.charging.domain.RecordTurn;
import dev.chargeline.charging.domain.Rerating;
import dev.chargeline.charging.domain.SessionOutcome.Unfunded;
import dev.chargeline.charging.domain.SessionOutcome.Unpaid;
import dev.chargeline.charging.domain.SessionOutcome.Work;
import dev.chargeline.charging.domain.SessionScene;
import dev.chargeline.platform.messaging.Message;
import dev.chargeline.platform.messaging.Outbox;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.node.ObjectNode;

@Component
class UsageBook {

  record CapCrossed(
      UUID accountId,
      UUID customerId,
      UUID bucketId,
      String code,
      Crossing.Kind kind,
      BigDecimal limit,
      BigDecimal used,
      String currency,
      boolean lifted,
      Instant validTo,
      Instant crossedAt) {}

  record AllowanceCrossed(
      UUID accountId,
      UUID customerId,
      UUID subscriptionId,
      UUID bucketId,
      Bucket.Unit unit,
      List<Integer> ratingGroups,
      BigDecimal ratio,
      BigDecimal granted,
      BigDecimal used,
      Instant validFrom,
      Instant validTo,
      Instant crossedAt) {}

  record Exhausted(
      UUID accountId,
      UUID customerId,
      UUID bucketId,
      String kind,
      BigDecimal limit,
      BigDecimal used,
      String currency,
      Instant exhaustedAt) {}

  record NotPaid(
      UUID unfundedId,
      UUID accountId,
      UUID customerId,
      UUID subscriptionId,
      Unpaid reason,
      int ratingGroup,
      BigDecimal units,
      BigDecimal listValue,
      String currency,
      Instant at) {}

  record Crossed(UUID bucketId, BigDecimal ratio, String kind, Instant at, Outbox.Row event) {}

  private final SessionTable table;
  private final Outbox outbox;
  private final Clock clock;
  private final MeterRegistry metrics;

  UsageBook(SessionTable table, Outbox outbox, Clock clock, MeterRegistry metrics) {
    this.table = table;
    this.outbox = outbox;
    this.clock = clock;
    this.metrics = metrics;
  }

  void write(SessionScene scene, Work work) {
    Account account = scene.account();
    table.write(work, ofCharges(account, work), ofUnfunded(scene, work));
    count(work.unfunded());
    cross(crossed(account, work.crossings()));
  }

  void write(List<RecordTurn.Turn> turns) {
    long late =
        table.write(
            turns.stream().map(turn -> outcome(turn.scene(), turn.work())).toList(),
            turns.stream().map(RecordTurn.Turn::booked).toList());
    afterCommit(() -> metrics.counter("cl.late.usage").increment(late));
    count(turns.stream().flatMap(turn -> turn.work().unfunded().stream()).toList());
    cross(
        turns.stream()
            .flatMap(turn -> crossed(turn.scene().account(), turn.work().crossings()).stream())
            .toList());
  }

  void rerate(List<Rerating.Turn> turns) {
    table.rerate(turns.stream().map(turn -> outcome(turn.scene(), turn.work())).toList());
    count(turns.stream().flatMap(turn -> turn.work().unfunded().stream()).toList());
    cross(
        turns.stream()
            .flatMap(turn -> crossed(turn.scene().account(), turn.work().crossings()).stream())
            .toList());
  }

  private ObjectNode outcome(SessionScene scene, Work work) {
    return SessionTable.outcome(work, ofCharges(scene.account(), work), ofUnfunded(scene, work));
  }

  private List<Outbox.Row> ofCharges(Account account, Work work) {
    return outbox.prepared(Charges.TOPIC, Charges.messages(account, work.charges()));
  }

  private List<Outbox.Row> ofUnfunded(SessionScene scene, Work work) {
    return told(work.unfunded(), scene.account(), scene.line().id());
  }

  private void cross(List<Crossed> crossings) {
    if (!crossings.isEmpty()) {
      List<String> made = table.cross(crossings);
      afterCommit(
          () -> made.forEach(kind -> metrics.counter("cl.thresholds", "kind", kind).increment()));
    }
  }

  void keep(List<Unfunded> unfunded) {
    Set<UUID> made = Set.copyOf(table.keep(unfunded, told(unfunded, null, null)));
    count(unfunded.stream().filter(one -> made.contains(one.id())).toList());
  }

  private List<Outbox.Row> told(List<Unfunded> unfunded, Account account, UUID line) {
    return outbox.prepared(
        Periods.TOPIC,
        unfunded.stream()
            .map(
                one ->
                    new Message(
                        (account == null ? one.id() : account.id()).toString(),
                        "usage.unfunded",
                        1,
                        Json.MAPPER.valueToTree(
                            new NotPaid(
                                one.id(),
                                one.accountId(),
                                account == null ? null : account.customerId(),
                                line,
                                one.reason(),
                                one.ratingGroup(),
                                BigDecimal.valueOf(one.units()),
                                one.valueAtList(),
                                one.valueAtList() == null || account == null
                                    ? null
                                    : account.currency(),
                                one.at()))))
            .toList());
  }

  private List<Crossed> crossed(Account account, List<Crossing> crossings) {
    Instant now = clock.instant();
    List<Outbox.Row> events =
        outbox.prepared(
            Periods.TOPIC,
            crossings.stream().map(crossing -> message(account, crossing, now)).toList());
    return IntStream.range(0, crossings.size())
        .mapToObj(
            number -> {
              Crossing one = crossings.get(number);
              return new Crossed(
                  one.bucket().id(),
                  one.ratio(),
                  one.bucket().kind() + "_" + one.kind(),
                  now,
                  one.told() ? events.get(number) : null);
            })
        .toList();
  }

  private static Message message(Account account, Crossing crossing, Instant now) {
    Bucket bucket = crossing.bucket();
    return switch (bucket.kind()) {
      case CAP ->
          Charges.message(
              account,
              "cap.threshold-crossed",
              new CapCrossed(
                  account.id(),
                  account.customerId(),
                  bucket.id(),
                  bucket.capCode(),
                  crossing.kind(),
                  bucket.granted(),
                  bucket.used(),
                  account.currency(),
                  bucket.liftedAt() != null,
                  bucket.validTo(),
                  now));
      case ALLOWANCE ->
          Charges.message(
              account,
              "balance.threshold-crossed",
              new AllowanceCrossed(
                  account.id(),
                  account.customerId(),
                  bucket.subscriptionId(),
                  bucket.id(),
                  bucket.unit(),
                  bucket.ratingGroups(),
                  crossing.ratio(),
                  bucket.granted(),
                  bucket.used(),
                  bucket.validFrom(),
                  bucket.validTo(),
                  now));
      case CREDIT, WALLET ->
          Charges.message(
              account,
              "balance.exhausted",
              new Exhausted(
                  account.id(),
                  account.customerId(),
                  bucket.id(),
                  bucket.kind().name(),
                  bucket.granted(),
                  bucket.used(),
                  account.currency(),
                  now));
    };
  }

  private void count(List<Unfunded> unfunded) {
    if (!unfunded.isEmpty()) {
      afterCommit(
          () ->
              unfunded.forEach(
                  one ->
                      metrics
                          .counter("cl.unfunded.units", "reason", one.reason().name())
                          .increment(one.units())));
    }
  }

  static void afterCommit(Runnable work) {
    TransactionSynchronizationManager.registerSynchronization(
        new TransactionSynchronization() {
          @Override
          public void afterCommit() {
            work.run();
          }
        });
  }
}
