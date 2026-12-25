package dev.chargeline.rating;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

public final class RatingKernel {

  private RatingKernel() {}

  public static RatingResult rate(RatingInput input) {
    Situation situation = input.situation();
    return situation
        .tariff()
        .<RatingResult>map(tariff -> rate(situation, tariff, input.units()))
        .orElseGet(() -> new NoPrice(situation.group()));
  }

  private static Rated rate(Situation situation, Tariff tariff, long units) {
    List<Step> steps = new ArrayList<>();
    long left = units;
    for (Allowance bucket : situation.allowances()) {
      if (left == 0) {
        break;
      }
      long taken = Math.min(left, bucket.available());
      long before = bucket.available();
      steps.add(new FromAllowance(bucket.id(), taken, before, before - taken));
      left -= taken;
    }

    List<Limit> limits = situation.limits();
    List<Limit> caps = limits.stream().filter(limit -> limit.kind() == Limit.Kind.CAP).toList();
    Room room = Room.of(tariff, situation.money(), caps, left);
    PriceRule price = tariff.price();
    long before = tariff.counter().units();
    Counter counter = tariff.counter().plus(room.units());
    long charged = price.stepsFor(counter.units()) - price.stepsFor(before);
    BigDecimal net = price.net().multiply(BigDecimal.valueOf(charged));
    if (room.units() > 0) {
      steps.add(
          switch (situation.money()) {
            case Wallet wallet ->
                new FromWallet(
                    wallet.id(),
                    room.units(),
                    charged,
                    net,
                    price.gross().multiply(BigDecimal.valueOf(charged)),
                    before,
                    counter.units());
            case Bill _ -> new OnTheBill(room.units(), charged, net, before, counter.units());
          });
    }
    long unfunded = left - room.units();
    if (unfunded > 0) {
      long worth = price.stepsFor(counter.units() + unfunded) - price.stepsFor(counter.units());
      steps.add(
          new Unfunded(unfunded, room.shortage(), price.net().multiply(BigDecimal.valueOf(worth))));
    }
    return new Rated(
        price,
        steps,
        limits.stream()
            .map(limit -> new Counted(limit.id(), net, limit.used(), limit.used().add(net)))
            .toList(),
        counter);
  }
}
