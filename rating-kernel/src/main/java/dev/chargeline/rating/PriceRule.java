package dev.chargeline.rating;

import java.math.BigDecimal;
import java.util.UUID;

public record PriceRule(UUID id, long minimum, long step, BigDecimal net, BigDecimal gross) {

  public PriceRule {
    Checks.units("a step", step, 1, Checks.MOST_UNITS);
    Checks.units("a minimum", minimum, 0, Checks.MOST_UNITS);
    if (minimum % step != 0) {
      throw new IllegalArgumentException("a minimum must be whole steps: " + minimum);
    }
    net = Checks.amount("a price", net);
    gross = Checks.amount("a price", gross);
    if (gross.compareTo(net) < 0) {
      throw new IllegalArgumentException("a gross price must not be below its net price");
    }
  }

  public static PriceRule of(UUID id, long minimum, long step, BigDecimal net, BigDecimal taxRate) {
    return new PriceRule(id, minimum, step, net, Rounding.grossStep(net, taxRate));
  }

  long stepsFor(long units) {
    if (units == 0) {
      return 0;
    }
    return minimum / step + Math.ceilDiv(Math.max(0, units - minimum), step);
  }

  long unitsWithin(long counter, long wanted, BigDecimal money, BigDecimal perStep) {
    if (perStep.signum() == 0) {
      return wanted;
    }
    long paid = stepsFor(counter);
    BigDecimal needed = BigDecimal.valueOf(stepsFor(counter + wanted) - paid);
    BigDecimal possible = money.max(BigDecimal.ZERO).divideToIntegralValue(perStep);
    if (possible.compareTo(needed) >= 0) {
      return wanted;
    }
    long end = (paid + possible.longValueExact()) * step;
    return end < minimum ? 0 : end - counter;
  }
}
