package dev.chargeline.charging.domain;

import dev.chargeline.charging.domain.Booking.Booked;
import dev.chargeline.charging.domain.Booking.Usage;
import dev.chargeline.charging.domain.SessionOutcome.Work;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;

public final class RecordTurn {

  private RecordTurn() {}

  public static Work of(
      SessionScene scene,
      UsageRecord record,
      Function<UUID, Optional<Plan>> plans,
      Instant now,
      Supplier<UUID> ids) {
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
    Usage usage =
        new Usage(
            null,
            Charge.Source.RECORD,
            record.key(),
            record.ratingGroup(),
            record.start(),
            record.end(),
            before.bookedUnits());
    Booking booking = new Booking(scene, plans, now, ids);
    Booked booked =
        booking.book(
            usage,
            before.recorded(
                record.start(), record.end(), record.units(), isEvent || record.isFinal()));
    return new Work(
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
  }
}
