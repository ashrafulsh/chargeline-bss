package dev.chargeline.charging.domain;

import dev.chargeline.rating.RatingGroup;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

public record UsageReport(
    Kind kind,
    UUID session,
    Client client,
    String subscriber,
    long sequence,
    Instant time,
    boolean repeated,
    String chargingId,
    String notifyUri,
    List<Group> groups,
    Set<Anomaly> anomalies) {

  public enum Kind {
    CREATE,
    UPDATE,
    RELEASE
  }

  public enum Anomaly {
    SEQUENCE_GAP,
    SEQUENCE_BACK,
    CONTENT_CHANGED,
    UNKNOWN_SESSION,
    FOREIGN_SESSION,
    NO_CHARGING_ID,
    TOTAL_DIFFERS,
    TIME_IMPLAUSIBLE,
    OTHER_SUBSCRIBER
  }

  public record Client(String id, boolean filesToo, String redirectTo) {}

  public record Group(int code, boolean asks, Long wanted, List<Container> used) {

    public Optional<RatingGroup> known() {
      return Arrays.stream(RatingGroup.values()).filter(group -> group.code() == code).findFirst();
    }

    boolean returnsItsQuota() {
      return asks || !used.isEmpty();
    }
  }

  public record Container(long sequence, long units, Instant at) {}

  public Instant earliest() {
    return times().min(Comparator.naturalOrder()).orElseThrow();
  }

  public UsageReport within(Instant oldest, Instant latest) {
    Instant sent = earlier(time, latest);
    Set<Anomaly> odd = EnumSet.noneOf(Anomaly.class);
    odd.addAll(anomalies);
    if (groups.stream()
        .flatMap(group -> group.used().stream())
        .anyMatch(used -> used.at().isBefore(oldest))) {
      odd.add(Anomaly.TIME_IMPLAUSIBLE);
    }
    return new UsageReport(
        kind,
        session,
        client,
        subscriber,
        sequence,
        sent,
        repeated,
        chargingId,
        notifyUri,
        groups.stream()
            .map(
                group ->
                    new Group(
                        group.code(),
                        group.asks(),
                        group.wanted(),
                        group.used().stream()
                            .map(
                                used ->
                                    new Container(
                                        used.sequence(),
                                        used.units(),
                                        used.at().isBefore(oldest)
                                            ? sent
                                            : earlier(used.at(), latest)))
                            .toList()))
            .toList(),
        odd);
  }

  private static Instant earlier(Instant one, Instant other) {
    return one.isBefore(other) ? one : other;
  }

  private Stream<Instant> times() {
    return Stream.concat(
        Stream.of(time),
        groups.stream().flatMap(group -> group.used().stream()).map(Container::at));
  }

  public String content() {
    StringBuilder costs = new StringBuilder();
    groups.stream()
        .sorted(Comparator.comparingInt(Group::code))
        .forEach(
            group -> {
              costs.append(group.code()).append(group.asks() ? '?' : '.').append(group.wanted());
              group.used().stream()
                  .sorted(Comparator.comparingLong(Container::sequence))
                  .forEach(
                      container ->
                          costs
                              .append(' ')
                              .append(container.sequence())
                              .append(':')
                              .append(container.units()));
              costs.append('\n');
            });
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256")
                  .digest(costs.toString().getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException missing) {
      throw new IllegalStateException(missing);
    }
  }
}
