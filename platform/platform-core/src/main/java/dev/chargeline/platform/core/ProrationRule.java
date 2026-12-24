package dev.chargeline.platform.core;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

public final class ProrationRule {

  public record Period(LocalDate start, LocalDate end) {

    public Period {
      if (!start.isBefore(end)) {
        throw new IllegalArgumentException("a period has at least one day: " + start + " " + end);
      }
    }

    public int days() {
      return Math.toIntExact(ChronoUnit.DAYS.between(start, end));
    }

    public int daysLeft(LocalDate from) {
      if (from.isBefore(start) || from.isAfter(end)) {
        throw new IllegalArgumentException(from + " is not in the period from " + start);
      }
      return Math.toIntExact(ChronoUnit.DAYS.between(from, end));
    }

    public BigDecimal rest(BigDecimal price, LocalDate from, int digits) {
      return part(price, daysLeft(from), days(), digits);
    }
  }

  private ProrationRule() {}

  public static BigDecimal part(BigDecimal price, int daysUsed, int daysInPeriod, int digits) {
    return price
        .multiply(BigDecimal.valueOf(daysUsed))
        .divide(BigDecimal.valueOf(daysInPeriod), digits, RoundingMode.HALF_UP);
  }
}
