package dev.chargeline.rating;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

final class Scenes {

  static final Instant NOW = Instant.parse("2027-01-16T10:00:00Z");
  static final UUID ALLOWANCE = id(1);
  static final UUID WALLET = id(2);
  static final UUID CAP = id(3);
  static final UUID CREDIT = id(4);
  static final UUID PRICE = id(9);

  private Scenes() {}

  static UUID id(long number) {
    return new UUID(0x0197_a000_0000_7000L, 0x8000_0000_0000_0000L | number);
  }

  static BigDecimal money(String amount) {
    return new BigDecimal(amount);
  }

  static PriceRule home() {
    return PriceRule.of(PRICE, 0, 102_400, money("0.001"), money("0.20"));
  }

  static PriceRule roaming() {
    return PriceRule.of(PRICE, 0, 102_400, money("0.002"), money("0.20"));
  }

  static PriceRule calls() {
    return PriceRule.of(PRICE, 60, 30, money("0.045"), money("0.20"));
  }

  static Allowance bytes(long number, long available) {
    return new Allowance(
        id(number),
        UsageUnit.BYTES,
        Set.of(RatingGroup.HOME_DATA),
        NOW,
        Instant.MAX,
        1,
        available,
        false);
  }

  static Limit cap(String limit, String used) {
    return new Limit(
        CAP,
        Limit.Kind.CAP,
        Set.of(RatingGroup.HOME_DATA, RatingGroup.ROAMING_DATA),
        NOW,
        Instant.MAX,
        money(limit),
        money(used),
        BigDecimal.ZERO,
        false);
  }

  static Limit credit(String limit, String used) {
    return new Limit(
        CREDIT,
        Limit.Kind.CREDIT,
        Set.of(RatingGroup.values()),
        NOW,
        Instant.MAX,
        money(limit),
        money(used),
        BigDecimal.ZERO,
        false);
  }

  static Wallet wallet(String available) {
    return new Wallet(WALLET, money(available));
  }

  static Situation at(
      RatingGroup group, PriceRule price, long counter, Money money, BucketView... buckets) {
    return new Situation(
        group,
        NOW,
        Optional.of(new Tariff(price, new Counter(new CounterKey(price.id()), counter))),
        money,
        Arrays.asList(buckets));
  }

  static Situation withoutPrice(RatingGroup group) {
    return new Situation(group, NOW, Optional.empty(), Money.BILL, List.of());
  }

  static Rated rated(Situation situation, long units) {
    return (Rated) RatingKernel.rate(new RatingInput(situation, units));
  }
}
