package dev.chargeline.charging.domain;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public record Match(
    UUID id,
    Kind kind,
    int ratingGroup,
    String chargingId,
    UUID liveSession,
    Instant openedAt,
    boolean filesExpected,
    boolean timeKnown,
    Instant fromAt,
    Instant toAt,
    Instant endedAt,
    boolean finalRecord,
    long onlineUnits,
    long recordUnits,
    long bookedUnits,
    Map<UUID, Long> counters) {

  public enum Kind {
    SESSION,
    EVENT
  }

  public static Match empty(
      UUID id,
      Kind kind,
      int ratingGroup,
      String chargingId,
      boolean filesExpected,
      boolean timeKnown,
      Instant at) {
    return new Match(
        id,
        kind,
        ratingGroup,
        chargingId,
        null,
        null,
        filesExpected,
        timeKnown,
        at,
        at,
        null,
        false,
        0,
        0,
        0,
        Map.of());
  }

  public Match takenBy(UUID session, Instant opened) {
    return with(
        session,
        opened,
        opened == null ? fromAt : earlier(fromAt, opened),
        opened == null ? toAt : later(toAt, opened),
        endedAt,
        finalRecord,
        onlineUnits,
        recordUnits,
        counters);
  }

  public Match reported(Instant from, Instant to, long units) {
    return with(
        liveSession,
        openedAt,
        earlier(fromAt, from),
        later(toAt, to),
        endedAt,
        finalRecord,
        Math.addExact(onlineUnits, units),
        recordUnits,
        counters);
  }

  public Match recorded(Instant from, Instant to, long units, boolean isFinal) {
    return with(
        liveSession,
        openedAt,
        earlier(fromAt, from),
        later(toAt, to),
        isFinal ? laterEnd(to) : endedAt,
        finalRecord || isFinal,
        onlineUnits,
        Math.addExact(recordUnits, units),
        counters);
  }

  public Match endedBy(Instant release) {
    return with(
        liveSession,
        openedAt,
        fromAt,
        toAt,
        laterEnd(release),
        finalRecord,
        onlineUnits,
        recordUnits,
        counters);
  }

  public Match counted(UUID price, long units) {
    Map<UUID, Long> all = new HashMap<>(counters);
    all.put(price, units);
    return with(
        liveSession, openedAt, fromAt, toAt, endedAt, finalRecord, onlineUnits, recordUnits, all);
  }

  Match countedFromZero() {
    Map<UUID, Long> none = new HashMap<>();
    counters.keySet().forEach(price -> none.put(price, 0L));
    return with(
        liveSession, openedAt, fromAt, toAt, endedAt, finalRecord, onlineUnits, recordUnits, none);
  }

  private Instant laterEnd(Instant end) {
    return endedAt == null ? end : later(endedAt, end);
  }

  private Match with(
      UUID session,
      Instant opened,
      Instant from,
      Instant to,
      Instant ended,
      boolean hasFinal,
      long online,
      long record,
      Map<UUID, Long> counted) {
    return new Match(
        id,
        kind,
        ratingGroup,
        chargingId,
        session,
        opened,
        filesExpected,
        timeKnown,
        from,
        to,
        ended,
        hasFinal,
        online,
        record,
        Math.max(online, record),
        counted);
  }

  private static Instant earlier(Instant one, Instant other) {
    return one.isBefore(other) ? one : other;
  }

  private static Instant later(Instant one, Instant other) {
    return one.isAfter(other) ? one : other;
  }
}
