package dev.chargeline.charging.domain;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.charging.domain.SessionOutcome.Work;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class OnlineOfflineEqualTest {

  private static final long SEED = 20270115;
  private static final int WORLDS = 500;
  private static final int USAGES = 20;

  private record Price(BigDecimal units, BigDecimal billed, BigDecimal net, BigDecimal gross) {}

  @Test
  void theSameUsageCostsTheSameLiveAndFromAFile() {
    int paid = 0;
    int refused = 0;
    for (int run = 0; run < WORLDS; run++) {
      Random random = new Random(SEED + run);
      long balances = random.nextLong();
      CapWorld live = world(new Random(balances));
      CapWorld files = world(new Random(balances));
      List<UUID> sessions = Stream.generate(UUID::randomUUID).limit(5).toList();
      for (int number = 1; number <= USAGES; number++) {
        UUID session = sessions.get(random.nextInt(sessions.size()));
        long units = 1 + random.nextLong(20 * CapWorld.STEP);

        Work online = live.uses(session, number, units);
        Work offline = files.reports(session.toString(), units);

        assertThat(prices(offline)).as("run " + run).isEqualTo(prices(online));
        assertThat(refusals(offline)).as("run " + run).isEqualTo(refusals(online));
        paid += online.charges().size();
        refused += online.unfunded().size();
      }
      assertThat(used(files)).as("run " + run).isEqualTo(used(live));
    }
    assertThat(paid).isGreaterThan(WORLDS * USAGES / 4);
    assertThat(refused).isGreaterThan(WORLDS * USAGES / 20);
  }

  private static CapWorld world(Random random) {
    boolean isPrepaid = random.nextBoolean();
    CapWorld world = new CapWorld(isPrepaid ? Account.Kind.PREPAID : Account.Kind.POSTPAID);
    if (random.nextBoolean()) {
      world.with(
          Bucket.Kind.ALLOWANCE, String.valueOf(random.nextLong(60 * CapWorld.STEP)), "0", null);
    }
    if (isPrepaid) {
      world.with(
          Bucket.Kind.WALLET, BigDecimal.valueOf(random.nextInt(400), 3).toString(), "0", null);
    } else {
      world.with(Bucket.Kind.CREDIT, "0.05", "0", null);
    }
    if (random.nextBoolean()) {
      Instant lifted = random.nextInt(4) == 0 ? Instant.EPOCH : null;
      world.with(
          Bucket.Kind.CAP, BigDecimal.valueOf(random.nextInt(300), 3).toString(), "0", lifted);
    }
    return world;
  }

  private static List<Price> prices(Work work) {
    return work.charges().stream()
        .map(one -> new Price(one.units(), one.billedUnits(), one.net(), one.gross()))
        .toList();
  }

  private static List<String> refusals(Work work) {
    return work.unfunded().stream()
        .map(one -> one.reason() + " " + one.units() + " " + one.valueAtList())
        .toList();
  }

  private static List<BigDecimal> used(CapWorld world) {
    List<BigDecimal> used = new ArrayList<>();
    Stream.of(Bucket.Kind.values())
        .map(world::bucket)
        .forEach(bucket -> used.add(bucket == null ? null : bucket.used().stripTrailingZeros()));
    return used;
  }
}
