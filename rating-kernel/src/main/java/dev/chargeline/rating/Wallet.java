package dev.chargeline.rating;

import java.math.BigDecimal;
import java.util.UUID;

public record Wallet(UUID id, BigDecimal available) implements Money {

  public Wallet {
    available = Checks.amount("a wallet", available);
  }
}
