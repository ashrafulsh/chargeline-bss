package dev.chargeline.charging.domain;

import dev.chargeline.charging.domain.ChargingRefused.Reason;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record BalanceChange(
    UUID id,
    UUID accountId,
    UUID customerId,
    UUID bucketId,
    String line,
    String offer,
    Bucket.Kind bucketKind,
    Bucket.Unit unit,
    String currency,
    BigDecimal amount,
    Why reasonCode,
    String note,
    State state,
    String requestedBy,
    Instant requestedAt,
    String decidedBy,
    Instant decidedAt) {

  public enum Why {
    GOODWILL,
    SERVICE_FAILURE,
    WRONG_CHARGE,
    WRONG_CREDIT
  }

  public enum State {
    PENDING,
    APPROVED,
    REJECTED
  }

  private static final BigDecimal MONEY_BELOW = new BigDecimal("1000000000");

  public static void check(Account account, Bucket bucket, BigDecimal amount) {
    if (bucket.kind().role() != Bucket.Role.FUNDING) {
      throw new ChargingRefused(Reason.BUCKET_NOT_CHANGEABLE);
    }
    boolean money = bucket.unit() == Bucket.Unit.MONEY;
    if (amount.signum() == 0
        || amount.stripTrailingZeros().scale() > (money ? account.digits() : 0)
        || (money && amount.abs().compareTo(MONEY_BELOW) >= 0)) {
      throw new ChargingRefused(Reason.AMOUNT_NOT_FITTING);
    }
    if (bucket.free().add(amount).signum() < 0) {
      throw new ChargingRefused(Reason.BALANCE_TOO_LOW);
    }
  }

  public void mayBeDecidedBy(String person) {
    if (state != State.PENDING) {
      throw new ChargingRefused(Reason.CHANGE_DECIDED);
    }
    if (requestedBy.equals(person)) {
      throw new ChargingRefused(Reason.FOUR_EYES);
    }
  }
}
