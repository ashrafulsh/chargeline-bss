package dev.chargeline.rating;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.OptionalLong;
import java.util.Random;
import java.util.random.RandomGenerator;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class SeededRatingPropertyTest {

  private static final long SEED =
      Long.getLong("rating.seed", RandomGenerator.getDefault().nextLong());
  private static final int CASES = 100_000;
  private static final long LARGEST = 5_000_000;

  private interface Property {
    void holds(RandomScene scene, Random random);
  }

  @BeforeAll
  static void sayTheSeed() {
    System.out.println("rating.seed=" + SEED);
  }

  @Test
  void manyReportsCostWhatOneReportCosts() {
    forEveryCase(
        (scene, random) -> {
          Rated whole = Scenes.rated(scene.situation(), scene.units());
          Situation now = scene.situation();
          BigDecimal net = BigDecimal.ZERO;
          BigDecimal gross = BigDecimal.ZERO;
          long unfunded = 0;
          long left = scene.units();
          while (left > 0) {
            long part = random.nextInt(4) == 0 ? left : 1 + random.nextLong(left);
            Rated report = Scenes.rated(now, part);
            net = net.add(report.net());
            gross = gross.add(report.fromWallet());
            unfunded += report.unfunded().map(Unfunded::units).orElse(0L);
            now = RandomScene.after(now, report);
            left -= part;
          }

          assertThat(net).isEqualByComparingTo(whole.net());
          assertThat(gross).isEqualByComparingTo(whole.fromWallet());
          assertThat(unfunded).isEqualTo(whole.unfunded().map(Unfunded::units).orElse(0L));
          assertThat(now).isEqualTo(RandomScene.after(scene.situation(), whole));
        });
  }

  @Test
  void moreUnitsNeverCostLess() {
    forEveryCase(
        (scene, random) ->
            assertThat(Scenes.rated(scene.situation(), scene.units() + 1).net())
                .isGreaterThanOrEqualTo(
                    Scenes.rated(scene.situation(), random.nextLong(scene.units() + 1)).net()));
  }

  @Test
  void noUnitIsLostAndEveryLimitCountsTheNetMoney() {
    forEveryCase(
        (scene, random) -> {
          Rated rated = Scenes.rated(scene.situation(), scene.units());

          assertThat(rated.steps().stream().mapToLong(Step::units).sum()).isEqualTo(scene.units());
          List<Limit> covering =
              scene.situation().buckets().stream()
                  .filter(Limit.class::isInstance)
                  .map(Limit.class::cast)
                  .filter(limit -> limit.groups().contains(scene.situation().group()))
                  .toList();
          assertThat(rated.counted())
              .extracting(Counted::limit)
              .containsExactlyElementsOf(covering.stream().map(Limit::id).toList());
          for (int place = 0; place < covering.size(); place++) {
            Counted counted = rated.counted().get(place);
            Limit limit = covering.get(place);
            assertThat(counted.usedAfter().subtract(limit.used()))
                .isEqualByComparingTo(rated.net());
            if (limit.kind() == Limit.Kind.CAP && !limit.lifted() && rated.net().signum() > 0) {
              assertThat(counted.usedAfter().add(limit.reserved()))
                  .isLessThanOrEqualTo(limit.limit());
            }
          }
          if (scene.situation().money() instanceof Wallet wallet) {
            assertThat(rated.fromWallet()).isLessThanOrEqualTo(wallet.available());
          }
        });
  }

  @Test
  void aGrantIsPaidByWhatItHoldsAndNoLargerOneIs() {
    forEveryCase(
        (scene, random) -> {
          QuotaDecision decision =
              QuotaPolicy.decide(new QuotaInput(scene.situation(), OptionalLong.empty(), 0));
          if (!(decision instanceof Grant grant)) {
            assertThat(decision).isInstanceOf(Refusal.class);
            return;
          }
          Rated used = Scenes.rated(scene.situation(), grant.units());
          assertThat(used.unfunded()).isEmpty();
          assertThat(grant.holds()).containsExactlyElementsOf(holdsFor(scene.situation(), used));
          if (grant.isLast()) {
            Rated more = Scenes.rated(scene.situation(), grant.units() + 1);
            boolean isPastCredit =
                scene.situation().buckets().stream()
                    .filter(Limit.class::isInstance)
                    .map(Limit.class::cast)
                    .filter(limit -> limit.kind() == Limit.Kind.CREDIT && !limit.lifted())
                    .filter(limit -> limit.groups().contains(scene.situation().group()))
                    .anyMatch(
                        limit ->
                            limit
                                    .used()
                                    .add(limit.reserved())
                                    .add(more.net())
                                    .compareTo(limit.limit())
                                > 0);
            assertThat(more.unfunded().isPresent() || isPastCredit).isTrue();
          }
        });
  }

  @Test
  void theOrderOfTheBucketsInTheInputDoesNotMatter() {
    forEveryCase(
        (scene, random) -> {
          Situation given = scene.situation();
          List<BucketView> shuffled = new ArrayList<>(given.buckets());
          Collections.shuffle(shuffled, random);
          Rated other =
              Scenes.rated(
                  new Situation(given.group(), given.at(), given.tariff(), given.money(), shuffled),
                  scene.units());
          Rated first = Scenes.rated(given, scene.units());

          assertThat(other.steps()).isEqualTo(first.steps());
          assertThat(other.counter()).isEqualTo(first.counter());
          assertThat(other.counted()).containsExactlyInAnyOrderElementsOf(first.counted());
        });
  }

  private static List<Hold> holdsFor(Situation situation, Rated used) {
    List<Hold> holds = new ArrayList<>();
    used.steps().stream()
        .filter(FromAllowance.class::isInstance)
        .map(FromAllowance.class::cast)
        .forEach(step -> holds.add(new UnitHold(step.bucket(), step.units())));
    if (used.fromWallet().signum() > 0) {
      holds.add(new MoneyHold(((Wallet) situation.money()).id(), used.fromWallet()));
    }
    used.counted().stream()
        .filter(counted -> counted.net().signum() > 0)
        .forEach(counted -> holds.add(new MoneyHold(counted.limit(), counted.net())));
    return holds;
  }

  private static void forEveryCase(Property property) {
    for (int number = 0; number < CASES; number++) {
      Random random = new Random(SEED + number);
      RandomScene scene = RandomScene.of(random, LARGEST);
      try {
        property.holds(scene, random);
      } catch (AssertionError | RuntimeException failed) {
        throw new AssertionError("seed " + SEED + ", case " + number + ", " + scene, failed);
      }
    }
  }
}
