package dev.chargeline.charging.domain;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public record Plan(
    UUID versionId, String code, String name, List<Price> prices, List<Allowance> allowances) {

  public enum PriceKind {
    RECURRING,
    ONE_TIME,
    USAGE
  }

  public enum Validity {
    CYCLE,
    ADDON_CYCLE
  }

  public record Price(
      PriceKind kind,
      Integer ratingGroup,
      AllowanceUnit unit,
      BigDecimal net,
      BigDecimal gross,
      Long stepUnits,
      Long minimumUnits,
      String taxCategory,
      BigDecimal taxRate) {}

  public record Allowance(
      List<Integer> ratingGroups,
      AllowanceUnit unit,
      long amount,
      Validity validity,
      int priority,
      boolean shareable,
      boolean stopWhenEmpty) {}

  public Optional<Price> fixed(PriceKind kind) {
    return prices.stream()
        .filter(price -> price.kind() == kind && price.gross().signum() > 0)
        .findFirst();
  }
}
