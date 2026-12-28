package dev.chargeline.mediation.domain;

import dev.chargeline.mediation.domain.FileLine.Usage;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public record UsageFact(
    String recordId,
    int part,
    boolean isFinal,
    String identifierKind,
    String identifier,
    int ratingGroup,
    Instant start,
    Instant end,
    long units,
    Long uplink,
    Long downlink,
    String network,
    String chargingId) {

  public static final Set<String> IDENTIFIER_KINDS = Set.of("SUPI", "MSISDN", "ACCESS_REF");

  private static final Pattern REFERENCE = Pattern.compile("[A-Za-z0-9._:/-]{1,64}");
  private static final Pattern IDENTIFIER = Pattern.compile("[!-~]{1,40}");
  private static final Pattern CHARGING_ID = Pattern.compile("[!-~]{1,60}");
  private static final Pattern NETWORK = Pattern.compile("[0-9]{5,6}");
  private static final Pattern MOMENT =
      Pattern.compile("20[0-9]{2}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(\\.[0-9]{1,6})?Z");
  private static final Set<Integer> RATING_GROUPS = Set.of(10, 20, 30, 40, 50, 90);
  private static final long MOST_UNITS = 1L << 53;
  private static final int LONGEST_SECONDS = 86_400;
  private static final int MOST_PARTS = 1_000_000;
  private static final int LARGEST_GROUP = 1_000_000_000;
  private static final Duration CLOCK_DIFFERENCE = Duration.ofMinutes(5);
  private static final Duration OLDEST = Duration.ofDays(90);

  public static Optional<UsageFact> of(Usage usage, boolean needsChargingId) {
    Optional<Long> part = within(usage.part(), 1, MOST_PARTS);
    Optional<Long> group = within(usage.ratingGroup(), 0, LARGEST_GROUP);
    Optional<Long> seconds = within(usage.seconds(), 0, LONGEST_SECONDS);
    Optional<Instant> start = moment(usage.start());
    boolean isReadable =
        REFERENCE.matcher(usage.recordId()).matches()
            && IDENTIFIER_KINDS.contains(usage.identifierKind())
            && IDENTIFIER.matcher(usage.identifier()).matches()
            && part.isPresent()
            && group.isPresent()
            && seconds.isPresent()
            && start.isPresent()
            && hasUnits(usage)
            && (usage.network().isEmpty() || NETWORK.matcher(usage.network()).matches())
            && (usage.chargingId().isEmpty()
                ? !needsChargingId
                : CHARGING_ID.matcher(usage.chargingId()).matches())
            && Set.of("F", "P").contains(usage.last());
    return isReadable
        ? Optional.of(
            new UsageFact(
                usage.recordId(),
                part.get().intValue(),
                usage.last().equals("F"),
                usage.identifierKind(),
                usage.identifier(),
                group.get().intValue(),
                start.get(),
                start.get().plusSeconds(seconds.get()),
                usage.units().longValueExact(),
                within(usage.uplink(), 0, MOST_UNITS).orElse(null),
                within(usage.downlink(), 0, MOST_UNITS).orElse(null),
                orNothing(usage.network()),
                orNothing(usage.chargingId())))
        : Optional.empty();
  }

  public Optional<Suspicion> suspicion(Instant receivedAt, Instant now) {
    if (!RATING_GROUPS.contains(ratingGroup)) {
      return Optional.of(Suspicion.UNKNOWN_RATING_GROUP);
    }
    if (start.isAfter(now.plus(CLOCK_DIFFERENCE))) {
      return Optional.of(Suspicion.FUTURE_EVENT);
    }
    return start.isBefore(receivedAt.minus(OLDEST))
        ? Optional.of(Suspicion.TOO_OLD)
        : Optional.empty();
  }

  public LocalDate day() {
    return LocalDate.ofInstant(start, ZoneOffset.UTC);
  }

  public byte[] key(String source) {
    return sha256(source + "|" + recordId + "|" + part);
  }

  public static byte[] contentHash(Usage usage) {
    return sha256(
        Stream.of(
                usage.recordId(),
                usage.identifierKind(),
                usage.identifier(),
                usage.ratingGroup(),
                usage.start(),
                usage.seconds(),
                usage.uplink(),
                usage.downlink(),
                usage.otherUnits(),
                usage.network(),
                usage.chargingId(),
                usage.part(),
                usage.last())
            .map(value -> value.length() + ":" + value)
            .collect(Collectors.joining()));
  }

  private static byte[] sha256(String text) {
    try {
      return MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
    } catch (NoSuchAlgorithmException missing) {
      throw new IllegalStateException(missing);
    }
  }

  private static boolean hasUnits(Usage usage) {
    return Stream.of(usage.uplink(), usage.downlink(), usage.otherUnits())
            .allMatch(units -> units.isEmpty() || within(units, 0, MOST_UNITS).isPresent())
        && !(usage.uplink() + usage.downlink() + usage.otherUnits()).isEmpty()
        && usage.units().compareTo(BigInteger.valueOf(MOST_UNITS)) <= 0;
  }

  private static Optional<Long> within(String text, long least, long most) {
    return WholeNumber.of(text)
        .filter(
            number ->
                number.compareTo(BigInteger.valueOf(least)) >= 0
                    && number.compareTo(BigInteger.valueOf(most)) <= 0)
        .map(BigInteger::longValueExact);
  }

  private static Optional<Instant> moment(String text) {
    try {
      return MOMENT.matcher(text).matches() ? Optional.of(Instant.parse(text)) : Optional.empty();
    } catch (DateTimeException noMoment) {
      return Optional.empty();
    }
  }

  private static String orNothing(String text) {
    return text.isEmpty() ? null : text;
  }
}
