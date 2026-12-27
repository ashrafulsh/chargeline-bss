package dev.chargeline.charging.domain;

import static java.math.BigDecimal.ZERO;

import java.math.BigDecimal;
import java.util.UUID;

public record Movement(
    UUID bucketId,
    Kind kind,
    BigDecimal granted,
    BigDecimal used,
    BigDecimal reserved,
    RefType refType,
    String refId) {

  public enum Kind {
    GRANT,
    LIMIT,
    TOPUP,
    MANUAL,
    REFUND,
    RENEWAL,
    PURCHASE,
    REVERSAL,
    RESERVE,
    RELEASE,
    SETTLE,
    EXPIRY
  }

  public enum RefType {
    BUCKET,
    ACCOUNT,
    PAYMENT,
    REQUEST,
    REFUND,
    CHARGE,
    RESERVATION
  }

  public static Movement grant(Bucket bucket) {
    return granted(
        bucket.id(), Kind.GRANT, bucket.granted(), RefType.BUCKET, bucket.id().toString());
  }

  public static Movement granted(
      UUID bucket, Kind kind, BigDecimal amount, RefType type, String ref) {
    return new Movement(bucket, kind, amount, ZERO, ZERO, type, ref);
  }

  static Movement held(UUID reservation, UUID bucket, BigDecimal amount) {
    return new Movement(
        bucket, Kind.RESERVE, ZERO, ZERO, amount, RefType.RESERVATION, reservation.toString());
  }

  static Movement givenBack(UUID reservation, UUID bucket, BigDecimal held, BigDecimal used) {
    return new Movement(
        bucket,
        used.signum() == 0 ? Kind.RELEASE : Kind.SETTLE,
        ZERO,
        used,
        held.negate(),
        RefType.RESERVATION,
        reservation.toString());
  }

  public static Movement used(UUID bucket, Kind kind, BigDecimal amount, UUID charge) {
    return new Movement(bucket, kind, ZERO, amount, ZERO, RefType.CHARGE, charge.toString());
  }
}
