package dev.chargeline.rating;

import static dev.chargeline.rating.Scenes.NOW;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.random.RandomGenerator;

record RandomScene(Situation situation, long units) {

  static RandomScene of(RandomGenerator random, long largest) {
    long step = 1 + random.nextLong(Math.max(1, largest / 10));
    long minimum = random.nextInt(3) * step;
    BigDecimal net = BigDecimal.valueOf(random.nextInt(8) == 0 ? 0 : random.nextInt(5_000), 6);
    PriceRule price =
        PriceRule.of(Scenes.PRICE, minimum, step, net, BigDecimal.valueOf(random.nextInt(30), 2));
    RatingGroup group = RatingGroup.HOME_DATA;
    List<BucketView> buckets = new ArrayList<>();
    for (int place = random.nextInt(4); place > 0; place--) {
      Instant from = NOW.minus(Duration.ofDays(random.nextInt(3) - 1L));
      buckets.add(
          new Allowance(
              Scenes.id(100 + place),
              UsageUnit.BYTES,
              random.nextInt(5) == 0 ? Set.of(RatingGroup.ROAMING_DATA) : Set.of(group),
              from,
              from.plus(Duration.ofDays(1 + random.nextInt(3))),
              random.nextInt(2),
              random.nextLong(largest / 4 + 1),
              random.nextBoolean()));
    }
    for (int place = random.nextInt(3); place > 0; place--) {
      BigDecimal limit = BigDecimal.valueOf(random.nextLong(40_000), 6);
      buckets.add(
          new Limit(
              Scenes.id(200 + place),
              random.nextInt(3) == 0 ? Limit.Kind.CREDIT : Limit.Kind.CAP,
              random.nextInt(5) == 0
                  ? EnumSet.of(RatingGroup.VOICE)
                  : EnumSet.allOf(RatingGroup.class),
              NOW,
              NOW.plus(Duration.ofDays(1)),
              limit,
              BigDecimal.valueOf(random.nextLong(limit.unscaledValue().longValue() + 1), 6),
              BigDecimal.valueOf(random.nextInt(3) * 100L, 6),
              random.nextInt(4) == 0));
    }
    Money money =
        random.nextBoolean()
            ? Money.BILL
            : new Wallet(Scenes.WALLET, BigDecimal.valueOf(random.nextLong(40_000), 6));
    long counter = random.nextBoolean() ? 0 : random.nextLong(largest);
    return new RandomScene(
        new Situation(
            group,
            NOW,
            Optional.of(new Tariff(price, new Counter(new CounterKey(price.id()), counter))),
            money,
            buckets),
        random.nextLong(largest + 1));
  }

  static Situation after(Situation before, Rated rated) {
    List<BucketView> buckets =
        before.buckets().stream()
            .<BucketView>map(
                bucket ->
                    switch (bucket) {
                      case Allowance allowance -> lessened(allowance, rated);
                      case Limit limit -> counted(limit, rated);
                    })
            .toList();
    Money money =
        before.money() instanceof Wallet wallet
            ? new Wallet(wallet.id(), wallet.available().subtract(rated.fromWallet()))
            : before.money();
    Tariff tariff = new Tariff(before.tariff().orElseThrow().price(), rated.counter());
    return new Situation(before.group(), before.at(), Optional.of(tariff), money, buckets);
  }

  private static Allowance lessened(Allowance bucket, Rated rated) {
    long used =
        rated.steps().stream()
            .filter(FromAllowance.class::isInstance)
            .map(FromAllowance.class::cast)
            .filter(step -> step.bucket().equals(bucket.id()))
            .mapToLong(FromAllowance::units)
            .sum();
    return new Allowance(
        bucket.id(),
        bucket.unit(),
        bucket.groups(),
        bucket.validFrom(),
        bucket.validTo(),
        bucket.priority(),
        bucket.available() - used,
        bucket.shared());
  }

  private static Limit counted(Limit limit, Rated rated) {
    BigDecimal used =
        rated.counted().stream()
            .filter(counted -> counted.limit().equals(limit.id()))
            .map(Counted::usedAfter)
            .findFirst()
            .orElse(limit.used());
    return new Limit(
        limit.id(),
        limit.kind(),
        limit.groups(),
        limit.validFrom(),
        limit.validTo(),
        limit.limit(),
        used,
        limit.reserved(),
        limit.lifted());
  }
}
