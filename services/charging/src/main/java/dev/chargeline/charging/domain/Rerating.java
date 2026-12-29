package dev.chargeline.charging.domain;

import dev.chargeline.charging.domain.ChargingRefused.Reason;
import dev.chargeline.charging.domain.SessionOutcome.Unfunded;
import dev.chargeline.charging.domain.SessionOutcome.Unpaid;
import dev.chargeline.charging.domain.SessionOutcome.Work;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public final class Rerating {

  public record Affected(UUID line, Match match, int version, boolean open, List<Charge> charges) {}

  public record Sums(int charges, BigDecimal before, BigDecimal after, BigDecimal unfunded) {

    public static final Sums NONE = new Sums(0, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);

    public Sums plus(Sums more) {
      return new Sums(
          charges + more.charges,
          before.add(more.before),
          after.add(more.after),
          unfunded.add(more.unfunded));
    }
  }

  public record Turn(SessionScene scene, Work work, Sums sums) {}

  private final UUID replaced;
  private final Plan named;
  private final String reason;
  private final Instant now;
  private final Supplier<UUID> ids;
  private final Map<UUID, Bucket> buckets = new HashMap<>();
  private Function<UUID, Plan> known;

  public Rerating(UUID replaced, Plan named, String reason, Instant now, Supplier<UUID> ids) {
    this.replaced = replaced;
    this.named = named;
    this.reason = reason;
    this.now = now;
    this.ids = ids;
  }

  public void knowing(Function<UUID, Plan> plans) {
    known = plans;
  }

  public Turn turn(SessionScene read, Affected row) {
    if (row.open()) {
      throw new ChargingRefused(Reason.SESSION_OPEN);
    }
    read.buckets().forEach(bucket -> buckets.putIfAbsent(bucket.id(), bucket));
    List<Movement> movements =
        row.charges().stream()
            .flatMap(charge -> charge.givingBack().stream())
            .collect(Collectors.toCollection(ArrayList::new));
    if (movements.stream().anyMatch(back -> isClosed(buckets.get(back.bucketId())))) {
      throw new ChargingRefused(Reason.RERATING_DAYS);
    }
    movements.forEach(
        back ->
            buckets.computeIfPresent(
                back.bucketId(), (id, bucket) -> bucket.moved(back.used(), back.reserved())));

    SessionScene scene =
        read.with(
            read.buckets().stream().map(bucket -> buckets.get(bucket.id())).toList(), List.of());
    Booking booking = new Booking(scene, version -> Optional.empty(), now, ids);
    Match match = row.match().countedFromZero();
    for (Charge charge : row.charges()) {
      Booking.Booked booked = booking.book(again(charge, row), match);
      match = booked.match();
      movements.addAll(booking.paidDirectly(booked.spent()));
    }
    if (booking.unfunded().stream().anyMatch(rest -> rest.reason() == Unpaid.NO_PRICE)) {
      throw new ChargingRefused(Reason.PRICE_MISSING);
    }
    scene.buckets().forEach(bucket -> buckets.put(bucket.id(), booking.bucket(bucket.id())));

    Work work =
        new Work(
            scene.account().id(),
            scene.line().id(),
            null,
            null,
            0,
            List.of(),
            List.of(),
            movements,
            List.of(match),
            List.of(),
            Stream.concat(
                    row.charges().stream().map(charge -> charge.reversed(ids.get(), reason)),
                    booking.charges().stream())
                .toList(),
            booking.unfunded(),
            booking.crossings(),
            null,
            null);
    return new Turn(
        scene,
        work,
        new Sums(
            row.charges().size(),
            net(row.charges()),
            net(booking.charges()),
            booking.unfunded().stream()
                .map(Unfunded::units)
                .map(BigDecimal::valueOf)
                .reduce(BigDecimal.ZERO, BigDecimal::add)));
  }

  private boolean isClosed(Bucket bucket) {
    return bucket != null && bucket.isClosedFor(now);
  }

  private Booking.Usage again(Charge charge, Affected row) {
    return new Booking.Usage(
        charge.source() == Charge.Source.RECORD ? null : row.match().liveSession(),
        charge.source(),
        charge.sourceRef(),
        charge.ratingGroup(),
        charge.eventStart(),
        charge.eventEnd(),
        row.match().bookedUnits() - charge.units().longValueExact(),
        row.version() + 1,
        offer(charge.offeringVersionId()));
  }

  private Plan offer(UUID paid) {
    return replaced == null || replaced.equals(paid) ? named : known.apply(paid);
  }

  private static BigDecimal net(List<Charge> charges) {
    return charges.stream().map(Charge::net).reduce(BigDecimal.ZERO, BigDecimal::add);
  }
}
