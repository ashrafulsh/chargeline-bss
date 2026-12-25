package dev.chargeline.rating;

import java.math.BigDecimal;
import java.util.UUID;

public record FromWallet(
    UUID bucket,
    long units,
    long steps,
    BigDecimal net,
    BigDecimal gross,
    long counterBefore,
    long counterAfter)
    implements Step {

  public BigDecimal tax() {
    return gross.subtract(net);
  }
}
