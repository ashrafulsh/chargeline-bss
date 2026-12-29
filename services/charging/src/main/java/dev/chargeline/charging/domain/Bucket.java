package dev.chargeline.charging.domain;

import dev.chargeline.rating.RatingGroup;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

public record Bucket(
    UUID id,
    UUID accountId,
    UUID subscriptionId,
    Kind kind,
    Unit unit,
    Instant liftedAt,
    List<Integer> ratingGroups,
    BigDecimal granted,
    BigDecimal used,
    BigDecimal reserved,
    int priority,
    Instant validFrom,
    Instant validTo,
    Source source,
    String sourceRef,
    BigDecimal warnRatio,
    BigDecimal extraNoticeAmount) {

  public enum Role {
    FUNDING,
    LIMIT
  }

  public enum Kind {
    ALLOWANCE(Role.FUNDING),
    WALLET(Role.FUNDING),
    CREDIT(Role.LIMIT),
    CAP(Role.LIMIT);

    private final Role role;

    Kind(Role role) {
      this.role = role;
    }

    public Role role() {
      return role;
    }
  }

  public enum Unit {
    BYTE,
    SECOND,
    MESSAGE,
    MONEY
  }

  public enum Source {
    ACCOUNT,
    PERIOD,
    CREDIT
  }

  public record PeriodRef(UUID item, LocalDate start, int place) {

    static PeriodRef of(String text) {
      String[] parts = text.split(":");
      return new PeriodRef(
          UUID.fromString(parts[0]), LocalDate.parse(parts[1]), Integer.parseInt(parts[2]));
    }

    @Override
    public String toString() {
      return item + ":" + start + ":" + place;
    }
  }

  public static final Duration USED_LATE = Duration.ofDays(90);
  private static final Instant FOR_EVER = Instant.parse("9999-12-31T00:00:00Z");
  private static final int AFTER_ALLOWANCES = 100;
  private static final List<Integer> ALL_PAID_USE =
      Arrays.stream(RatingGroup.values())
          .filter(group -> group != RatingGroup.ZERO_RATED)
          .map(RatingGroup::code)
          .toList();

  public Bucket(
      UUID id,
      UUID accountId,
      UUID subscriptionId,
      Kind kind,
      Unit unit,
      Instant liftedAt,
      List<Integer> ratingGroups,
      BigDecimal granted,
      BigDecimal used,
      BigDecimal reserved,
      int priority,
      Instant validFrom,
      Instant validTo,
      Source source,
      String sourceRef) {
    this(
        id,
        accountId,
        subscriptionId,
        kind,
        unit,
        liftedAt,
        ratingGroups,
        granted,
        used,
        reserved,
        priority,
        validFrom,
        validTo,
        source,
        sourceRef,
        null,
        null);
  }

  static Bucket wallet(UUID id, Account account, Instant now) {
    return money(id, account, Kind.WALLET, BigDecimal.ZERO, now, FOR_EVER)
        .from(Source.ACCOUNT, account.id().toString());
  }

  static Bucket credit(UUID id, Account account, Cycle.Running period) {
    return money(id, account, Kind.CREDIT, account.creditLimit(), period.start(), period.end())
        .from(Source.CREDIT, creditRef(account, period));
  }

  static Bucket cap(UUID id, Account account, Cycle.Running period, CapPolicy policy) {
    return new Bucket(
        id,
        account.id(),
        null,
        Kind.CAP,
        Unit.MONEY,
        null,
        policy.ratingGroups(),
        policy.defaultAmount(),
        BigDecimal.ZERO,
        BigDecimal.ZERO,
        AFTER_ALLOWANCES,
        period.start(),
        period.end(),
        Source.ACCOUNT,
        capRef(account, period, policy.code()),
        policy.warnRatio(),
        policy.extraNoticeAmount());
  }

  static String capRef(Account account, Cycle.Running period, String code) {
    return creditRef(account, period) + ":" + code;
  }

  static String creditRef(Account account, Cycle.Running period) {
    return account.id() + ":" + period.days().start();
  }

  private static Bucket money(
      UUID id, Account account, Kind kind, BigDecimal granted, Instant from, Instant to) {
    return new Bucket(
        id,
        account.id(),
        null,
        kind,
        Unit.MONEY,
        null,
        ALL_PAID_USE,
        granted,
        BigDecimal.ZERO,
        BigDecimal.ZERO,
        AFTER_ALLOWANCES,
        from,
        to,
        Source.ACCOUNT,
        "");
  }

  private Bucket from(Source origin, String ref) {
    return new Bucket(
        id,
        accountId,
        subscriptionId,
        kind,
        unit,
        liftedAt,
        ratingGroups,
        granted,
        used,
        reserved,
        priority,
        validFrom,
        validTo,
        origin,
        ref);
  }

  public UUID item() {
    return source == Source.PERIOD ? PeriodRef.of(sourceRef).item() : null;
  }

  public String capCode() {
    return kind == Kind.CAP ? sourceRef.substring(sourceRef.lastIndexOf(':') + 1) : null;
  }

  boolean isClosedFor(Instant now) {
    return kind.role() == Role.FUNDING && !validTo.isAfter(now.minus(USED_LATE));
  }

  boolean covers(Instant at) {
    return !validFrom.isAfter(at) && validTo.isAfter(at);
  }

  Bucket moved(BigDecimal moreUsed, BigDecimal moreReserved) {
    return new Bucket(
        id,
        accountId,
        subscriptionId,
        kind,
        unit,
        liftedAt,
        ratingGroups,
        granted,
        used.add(moreUsed),
        reserved.add(moreReserved),
        priority,
        validFrom,
        validTo,
        source,
        sourceRef,
        warnRatio,
        extraNoticeAmount);
  }

  public BigDecimal free() {
    return granted.subtract(used).subtract(reserved);
  }
}
