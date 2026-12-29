package dev.chargeline.charging.domain;

import dev.chargeline.charging.domain.SessionOutcome.Work;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Stream;

public final class RecordTurn {

  public enum Outcome {
    RATED,
    PARTLY_FUNDED,
    UNFUNDED,
    MATCHED;

    static Outcome of(Work work) {
      if (work.charges().isEmpty()) {
        return work.unfunded().isEmpty() ? MATCHED : UNFUNDED;
      }
      return work.unfunded().isEmpty() ? RATED : PARTLY_FUNDED;
    }
  }

  public record Booked(String key, UUID matchId, LocalDate eventDay, Outcome outcome, long units) {}

  public record Turn(SessionScene scene, Work work, Booked booked) {}

  private record Row(UUID line, Match match) {}

  private final Function<UUID, Optional<Plan>> plans;
  private final Instant now;
  private final Supplier<UUID> ids;
  private final Map<UUID, Bucket> buckets = new HashMap<>();
  private final Map<UUID, Row> rows = new LinkedHashMap<>();

  public RecordTurn(Function<UUID, Optional<Plan>> plans, Instant now, Supplier<UUID> ids) {
    this.plans = plans;
    this.now = now;
    this.ids = ids;
  }

  public Turn book(SessionScene read, UsageRecord record) {
    SessionScene scene =
        read.with(
            read.buckets().stream()
                .map(bucket -> buckets.getOrDefault(bucket.id(), bucket))
                .toList(),
            candidates(read, record));
    boolean isEvent = record.kind() == Match.Kind.EVENT;
    Optional<Match> found =
        isEvent
            ? MatchRows.ofEventRecord(scene.candidates(), record.chargingId(), record.start())
            : MatchRows.ofRecord(
                scene.candidates(), record.start(), record.end(), record.isFinal());
    Match before =
        found.orElseGet(
            () ->
                Match.empty(
                    ids.get(),
                    record.kind(),
                    record.ratingGroup(),
                    record.chargingId(),
                    isEvent || record.chargingId() != null,
                    true,
                    record.start()));
    Booking.Usage usage =
        new Booking.Usage(
            null,
            Charge.Source.RECORD,
            record.key(),
            record.ratingGroup(),
            record.start(),
            record.end(),
            before.bookedUnits());
    Booking booking = new Booking(scene, plans, now, ids);
    Booking.Booked booked =
        booking.book(
            usage,
            before.recorded(
                record.start(), record.end(), record.units(), isEvent || record.isFinal()));
    Work work =
        new Work(
            scene.account().id(),
            scene.line().id(),
            null,
            null,
            0,
            List.of(),
            List.of(),
            booking.paidDirectly(booked.spent()),
            List.of(booked.match()),
            List.of(),
            booking.charges(),
            booking.unfunded(),
            booking.crossings(),
            null,
            null);
    scene.buckets().forEach(bucket -> buckets.put(bucket.id(), booking.bucket(bucket.id())));
    rows.put(booked.match().id(), new Row(scene.line().id(), booked.match()));
    return new Turn(
        scene,
        work,
        new Booked(
            record.key(),
            booked.match().id(),
            LocalDate.ofInstant(record.start(), ZoneOffset.UTC),
            Outcome.of(work),
            record.units()));
  }

  private List<Match> candidates(SessionScene read, UsageRecord record) {
    List<Match> all = new ArrayList<>();
    read.candidates().stream().filter(row -> !rows.containsKey(row.id())).forEach(all::add);
    Stream<Match> here =
        rows.values().stream()
            .filter(row -> row.line().equals(read.line().id()))
            .map(Row::match)
            .filter(row -> row.kind() == record.kind())
            .filter(row -> row.ratingGroup() == record.ratingGroup())
            .filter(
                row ->
                    row.kind() == Match.Kind.EVENT
                        || record.chargingId() != null
                            && record.chargingId().equals(row.chargingId()));
    here.forEach(all::add);
    return all;
  }
}
