package dev.chargeline.charging.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Stream;

public final class MatchRows {

  private static final String OF_ONE_RECORD = "record:";
  private static final Duration CLOCKS = Duration.ofSeconds(2);
  private static final Duration FAR = Duration.ofHours(24);
  private static final Duration SAME_EVENT = Duration.ofSeconds(60);

  private MatchRows() {}

  public static Optional<Match> ofKnownSession(Collection<Match> rows, Instant opened) {
    Instant from = opened.minus(CLOCKS);
    Instant beyond = opened.plus(CLOCKS);
    return free(rows)
        .filter(
            row ->
                !row.fromAt().isBefore(from)
                        && (row.endedAt() == null || !row.endedAt().plus(CLOCKS).isBefore(opened))
                    || !row.toAt().isBefore(beyond))
        .min(
            Comparator.comparing((Match row) -> Duration.between(row.fromAt(), opened).abs())
                .thenComparing(Match::fromAt)
                .thenComparing(Match::id));
  }

  public static Optional<Match> ofUnknownSession(
      Collection<Match> rows, Instant reported, boolean isMeasured) {
    return free(rows)
        .filter(row -> gap(row, reported, reported).compareTo(FAR) <= 0)
        .filter(
            row ->
                !isMeasured
                    || row.endedAt() == null
                    || !row.endedAt().plus(CLOCKS).isBefore(reported))
        .min(
            Comparator.comparing((Match row) -> gap(row, reported, reported))
                .thenComparing(Match::fromAt, Comparator.reverseOrder())
                .thenComparing(Match::id));
  }

  public static Optional<Match> ofRecord(
      Collection<Match> rows, Instant start, Instant end, boolean isFinal) {
    return rows.stream()
        .filter(row -> row.kind() == Match.Kind.SESSION && row.filesExpected())
        .filter(
            row ->
                row.endedAt() == null
                    || start.isBefore(row.endedAt())
                    || !end.isAfter(row.endedAt().plus(CLOCKS)))
        .filter(row -> row.openedAt() == null || end.isAfter(row.openedAt().minus(CLOCKS)))
        .filter(row -> !(isFinal && row.finalRecord()))
        .filter(row -> gap(row, start, end).compareTo(FAR) <= 0)
        .min(
            Comparator.comparing((Match row) -> overlap(row, start, end), Comparator.reverseOrder())
                .thenComparing(row -> gap(row, start, end))
                .thenComparing(row -> Duration.between(row.fromAt(), start).abs())
                .thenComparing(Match::id));
  }

  public static Optional<Match> ofEvent(
      Collection<Match> rows, String chargingId, Instant at, boolean isTimeKnown) {
    Predicate<Match> isFree = row -> row.liveSession() == null;
    return near(rows, isFree, chargingId, at)
        .or(
            () ->
                isTimeKnown || chargingId == null
                    ? Optional.empty()
                    : nearest(
                        rows,
                        isFree
                            .and(row -> chargingId.equals(row.chargingId()))
                            .and(row -> isWithin(row.fromAt(), at.minus(FAR), at)),
                        at));
  }

  public static Optional<Match> ofEventRecord(
      Collection<Match> rows, String chargingId, Instant at) {
    Predicate<Match> isFree = row -> !row.finalRecord() && row.filesExpected();
    return near(rows, isFree, chargingId, at)
        .or(
            () ->
                chargingId == null
                    ? Optional.empty()
                    : nearest(
                        rows,
                        isFree
                            .and(row -> !row.timeKnown())
                            .and(row -> chargingId.equals(row.chargingId()))
                            .and(row -> isWithin(row.fromAt(), at, at.plus(FAR))),
                        at));
  }

  public static String ofOneRecord(UUID record) {
    return OF_ONE_RECORD + record;
  }

  private static boolean isOfOneRecord(String chargingId) {
    return chargingId != null && chargingId.startsWith(OF_ONE_RECORD);
  }

  private static Stream<Match> free(Collection<Match> rows) {
    return rows.stream()
        .filter(row -> row.kind() == Match.Kind.SESSION)
        .filter(row -> row.liveSession() == null && row.filesExpected());
  }

  private static Optional<Match> near(
      Collection<Match> rows, Predicate<Match> isFree, String chargingId, Instant at) {
    return nearest(
        rows,
        isFree
            .and(
                row ->
                    chargingId == null && !isOfOneRecord(row.chargingId())
                        || row.chargingId() == null && !isOfOneRecord(chargingId)
                        || Objects.equals(chargingId, row.chargingId()))
            .and(row -> isWithin(row.fromAt(), at.minus(SAME_EVENT), at.plus(SAME_EVENT))),
        at);
  }

  private static Optional<Match> nearest(
      Collection<Match> rows, Predicate<Match> fits, Instant at) {
    return rows.stream()
        .filter(row -> row.kind() == Match.Kind.EVENT)
        .filter(fits)
        .min(
            Comparator.comparing((Match row) -> Duration.between(row.fromAt(), at).abs())
                .thenComparing(Match::fromAt)
                .thenComparing(Match::id));
  }

  private static boolean isWithin(Instant moment, Instant first, Instant last) {
    return !moment.isBefore(first) && !moment.isAfter(last);
  }

  private static Duration gap(Match row, Instant start, Instant end) {
    if (end.isBefore(row.fromAt())) {
      return Duration.between(end, row.fromAt());
    }
    return start.isAfter(row.toAt()) ? Duration.between(row.toAt(), start) : Duration.ZERO;
  }

  private static Duration overlap(Match row, Instant start, Instant end) {
    Instant first = row.fromAt().isAfter(start) ? row.fromAt() : start;
    Instant last = row.toAt().isBefore(end) ? row.toAt() : end;
    return last.isAfter(first) ? Duration.between(first, last) : Duration.ZERO;
  }
}
