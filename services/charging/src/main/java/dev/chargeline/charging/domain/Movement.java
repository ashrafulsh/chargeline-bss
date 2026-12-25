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
    SETTLE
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

  public static Movement used(UUID bucket, Kind kind, BigDecimal amount, UUID charge) {
    return new Movement(bucket, kind, ZERO, amount, ZERO, RefType.CHARGE, charge.toString());
  }
}
