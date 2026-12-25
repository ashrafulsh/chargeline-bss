package dev.chargeline.rating;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public final class QuotaPolicy {

  private static final long MEBIBYTE = 1L << 20;
  private static final long GIBIBYTE = 1L << 30;
  private static final int THRESHOLD_PART = 5;

  private QuotaPolicy() {}

  public static QuotaDecision decide(QuotaInput input) {
    Situation situation = input.situation();
    return situation
        .tariff()
        .map(tariff -> decide(input, situation, tariff))
        .orElseGet(() -> new NoPrice(situation.group()));
  }

  private static QuotaDecision decide(QuotaInput input, Situation situation, Tariff tariff) {
    List<Allowance> allowances = situation.allowances();
    List<Limit> limits = situation.limits();
    Room most = Room.of(tariff, situation.money(), limits, Checks.MOST_UNITS);
    long available = most.units();
    for (Allowance bucket : allowances) {
      available = Math.min(Checks.MOST_UNITS, available + bucket.available());
    }
    if (available == 0) {
      return new Refusal(most.shortage());
    }

    long usual = usual(situation.group(), available);
    long left = Math.min(usual, input.requested().orElse(usual));
    long units = 0;
    boolean waitsForItsShare = false;
    List<Hold> holds = new ArrayList<>();
    for (Allowance bucket : allowances) {
      if (left == 0 || waitsForItsShare) {
        break;
      }
      long taken = Math.min(left, bucket.shared() ? share(bucket, input) : bucket.available());
      holds.add(new UnitHold(bucket.id(), taken));
      units += taken;
      left -= taken;
      waitsForItsShare = bucket.shared();
    }
    if (!waitsForItsShare) {
      long paid = Math.min(left, most.units());
      units += paid;
      holds.addAll(holdsOfMoney(situation, tariff, limits, paid));
    }
    Optional<Shortage> endedBy =
        units == available ? Optional.of(most.shortage()) : Optional.empty();
    return new Grant(units, units / THRESHOLD_PART, endedBy, holds);
  }

  private static List<Hold> holdsOfMoney(
      Situation situation, Tariff tariff, List<Limit> limits, long units) {
    PriceRule price = tariff.price();
    long counter = tariff.counter().units();
    BigDecimal steps =
        BigDecimal.valueOf(price.stepsFor(counter + units) - price.stepsFor(counter));
    List<Hold> holds = new ArrayList<>();
    if (situation.money() instanceof Wallet wallet) {
      holds.add(new MoneyHold(wallet.id(), price.gross().multiply(steps)));
    }
    limits.forEach(limit -> holds.add(new MoneyHold(limit.id(), price.net().multiply(steps))));
    holds.removeIf(hold -> hold instanceof MoneyHold money && money.amount().signum() == 0);
    return holds;
  }

  private static long share(Allowance bucket, QuotaInput input) {
    long available = bucket.available();
    long share = available / Math.max(1, input.otherSessions());
    return Math.max(share, available >= MEBIBYTE ? MEBIBYTE : 1);
  }

  private static long usual(RatingGroup group, long available) {
    return switch (group) {
      case HOME_DATA -> available >= GIBIBYTE ? 100 * MEBIBYTE : 10 * MEBIBYTE;
      case ROAMING_DATA -> 5 * MEBIBYTE;
      case VOICE -> 300;
      case SMS -> 1;
      case FIXED_DATA -> GIBIBYTE;
      case ZERO_RATED -> throw new IllegalArgumentException("zero rated use needs no quota");
    };
  }
}
