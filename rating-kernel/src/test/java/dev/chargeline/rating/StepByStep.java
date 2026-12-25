package dev.chargeline.rating;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;

final class StepByStep {

  record Outcome(
      long allowance,
      long charged,
      long unfunded,
      BigDecimal net,
      BigDecimal fromWallet,
      long counter) {}

  private StepByStep() {}

  static Outcome rate(Situation situation, long units) {
    long left = units;
    long fromAllowance = 0;
    List<Allowance> allowances =
        situation.buckets().stream()
            .filter(Allowance.class::isInstance)
            .map(Allowance.class::cast)
            .filter(bucket -> bucket.groups().contains(situation.group()))
            .filter(bucket -> !situation.at().isBefore(bucket.validFrom()))
            .filter(bucket -> situation.at().isBefore(bucket.validTo()))
            .sorted(
                Comparator.comparing(Allowance::validTo)
                    .thenComparing(Allowance::priority)
                    .thenComparing(Allowance::id))
            .toList();
    for (Allowance bucket : allowances) {
      for (long unit = 0; unit < bucket.available() && left > 0; unit++) {
        left--;
        fromAllowance++;
      }
    }

    Tariff tariff = situation.tariff().orElseThrow();
    PriceRule price = tariff.price();
    long counter = tariff.counter().units();
    long paid = paidUntil(price, counter);
    BigDecimal net = BigDecimal.ZERO;
    BigDecimal gross = BigDecimal.ZERO;
    long charged = 0;
    while (left > 0) {
      if (counter == paid) {
        long steps = counter == 0 && price.minimum() > 0 ? price.minimum() / price.step() : 1;
        BigDecimal nextNet = net.add(price.net().multiply(BigDecimal.valueOf(steps)));
        BigDecimal nextGross = gross.add(price.gross().multiply(BigDecimal.valueOf(steps)));
        if (!isPossible(situation, price, nextNet, nextGross)) {
          break;
        }
        net = nextNet;
        gross = nextGross;
        paid += steps * price.step();
      }
      counter++;
      charged++;
      left--;
    }
    BigDecimal fromWallet = situation.money() instanceof Wallet ? gross : BigDecimal.ZERO;
    return new Outcome(fromAllowance, charged, left, net, fromWallet, counter);
  }

  private static long paidUntil(PriceRule price, long counter) {
    if (counter == 0) {
      return 0;
    }
    long paid = price.minimum();
    while (paid < counter) {
      paid += price.step();
    }
    return paid;
  }

  private static boolean isPossible(
      Situation situation, PriceRule price, BigDecimal net, BigDecimal gross) {
    if (price.net().signum() == 0) {
      return true;
    }
    if (situation.money() instanceof Wallet wallet && gross.compareTo(wallet.available()) > 0) {
      return false;
    }
    return situation.buckets().stream()
        .filter(Limit.class::isInstance)
        .map(Limit.class::cast)
        .filter(limit -> limit.kind() == Limit.Kind.CAP && !limit.lifted())
        .filter(limit -> limit.groups().contains(situation.group()))
        .allMatch(
            limit -> limit.used().add(limit.reserved()).add(net).compareTo(limit.limit()) <= 0);
  }
}
