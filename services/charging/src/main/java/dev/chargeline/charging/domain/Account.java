package dev.chargeline.charging.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Currency;
import java.util.UUID;

public record Account(
    UUID id,
    UUID customerId,
    Kind kind,
    String currency,
    Cycle cycle,
    BigDecimal creditLimit,
    long version,
    Instant renewAt,
    long txid) {

  public enum Kind {
    POSTPAID,
    PREPAID
  }

  public boolean isPrepaid() {
    return kind == Kind.PREPAID;
  }

  public int digits() {
    return Currency.getInstance(currency).getDefaultFractionDigits();
  }
}
