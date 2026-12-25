package dev.chargeline.charging.application;

import dev.chargeline.charging.domain.Account;
import dev.chargeline.charging.domain.Bucket;
import dev.chargeline.charging.domain.Movement;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record BalanceView(
    UUID accountId,
    UUID customerId,
    Account.Kind kind,
    String currency,
    Instant periodStart,
    Instant periodEnd,
    List<Share> buckets) {

  public record Share(
      UUID id,
      Bucket.Kind kind,
      Bucket.Unit unit,
      UUID subscriptionId,
      String line,
      String offer,
      List<Integer> ratingGroups,
      BigDecimal granted,
      BigDecimal used,
      BigDecimal reserved,
      BigDecimal free,
      Instant validFrom,
      Instant validTo) {}

  public record Entry(
      long id,
      Instant at,
      UUID bucketId,
      Bucket.Kind bucketKind,
      Bucket.Unit unit,
      Movement.Kind kind,
      BigDecimal granted,
      BigDecimal used,
      BigDecimal reserved,
      Movement.RefType refType,
      String refId) {}
}
