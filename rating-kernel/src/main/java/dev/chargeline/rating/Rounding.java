package dev.chargeline.rating;

import java.math.BigDecimal;
import java.math.RoundingMode;

public final class Rounding {

  private static final int SCALE = 6;

  private Rounding() {}

  static BigDecimal exact(BigDecimal amount) {
    if (amount.stripTrailingZeros().scale() > SCALE) {
      throw new IllegalArgumentException("more than " + SCALE + " digits: " + amount);
    }
    return amount.setScale(SCALE);
  }

  public static BigDecimal grossStep(BigDecimal net, BigDecimal taxRate) {
    return withTax(net, taxRate).setScale(SCALE, RoundingMode.HALF_UP);
  }

  public static BigDecimal fixedGross(BigDecimal net, BigDecimal taxRate, int currencyDigits) {
    return withTax(net, taxRate).setScale(currencyDigits, RoundingMode.HALF_UP);
  }

  private static BigDecimal withTax(BigDecimal net, BigDecimal taxRate) {
    return net.multiply(BigDecimal.ONE.add(taxRate));
  }
}
