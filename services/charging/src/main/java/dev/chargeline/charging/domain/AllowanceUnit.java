package dev.chargeline.charging.domain;

import dev.chargeline.platform.core.ProrationRule.Period;
import java.math.BigInteger;
import java.time.LocalDate;

public enum AllowanceUnit {
  BYTE(1024 * 1024),
  SECOND(60),
  MESSAGE(1);

  private final long whole;

  AllowanceUnit(long whole) {
    this.whole = whole;
  }

  public long part(long granted, Period period, LocalDate from) {
    BigInteger[] parts =
        BigInteger.valueOf(granted)
            .multiply(BigInteger.valueOf(period.daysLeft(from)))
            .divideAndRemainder(BigInteger.valueOf(whole * period.days()));
    long rounded = (parts[0].longValueExact() + parts[1].signum()) * whole;
    return Math.min(granted, rounded);
  }
}
