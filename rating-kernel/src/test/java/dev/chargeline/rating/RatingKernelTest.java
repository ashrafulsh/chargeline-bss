package dev.chargeline.rating;

import static dev.chargeline.rating.RatingGroup.HOME_DATA;
import static dev.chargeline.rating.RatingGroup.ROAMING_DATA;
import static dev.chargeline.rating.RatingGroup.VOICE;
import static dev.chargeline.rating.Scenes.CAP;
import static dev.chargeline.rating.Scenes.NOW;
import static dev.chargeline.rating.Scenes.PRICE;
import static dev.chargeline.rating.Scenes.WALLET;
import static dev.chargeline.rating.Scenes.at;
import static dev.chargeline.rating.Scenes.bytes;
import static dev.chargeline.rating.Scenes.calls;
import static dev.chargeline.rating.Scenes.cap;
import static dev.chargeline.rating.Scenes.credit;
import static dev.chargeline.rating.Scenes.home;
import static dev.chargeline.rating.Scenes.id;
import static dev.chargeline.rating.Scenes.money;
import static dev.chargeline.rating.Scenes.rated;
import static dev.chargeline.rating.Scenes.roaming;
import static dev.chargeline.rating.Scenes.wallet;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class RatingKernelTest {

  private static final long LARGEST = 1L << 53;

  @Test
  void aMissingPriceIsNeverZero() {
    assertThat(RatingKernel.rate(new RatingInput(Scenes.withoutPrice(VOICE), 10)))
        .isEqualTo(new NoPrice(VOICE));
  }

  @Test
  void aPriceOfZeroCostsNothingWhateverIsLeft() {
    PriceRule free = PriceRule.of(PRICE, 0, 1, BigDecimal.ZERO, money("0.20"));

    Rated rated = rated(at(HOME_DATA, free, 0, wallet("0"), cap("1", "1")), LARGEST);

    assertThat(rated.net()).hasToString("0.000000");
    assertThat(rated.unfunded()).isEmpty();
    assertThat(rated.counter().units()).isEqualTo(LARGEST);
  }

  @Test
  void anAllowanceEndsInsideAReport() {
    Rated rated = rated(at(HOME_DATA, home(), 0, Money.BILL, bytes(1, 100)), 102_501);

    assertThat(rated.steps())
        .containsExactly(
            new FromAllowance(id(1), 100, 100, 0),
            new OnTheBill(102_401, 2, money("0.002000"), 0, 102_401));
  }

  @Test
  void theBucketThatEndsFirstPaysFirstThenThePriorityThenTheId() {
    Instant soon = NOW.plus(Duration.ofDays(1));
    List<Allowance> buckets =
        List.of(
            bucket(5, Instant.MAX, 0), bucket(4, soon, 2), bucket(3, soon, 1), bucket(2, soon, 1));

    Rated rated =
        rated(at(HOME_DATA, home(), 0, Money.BILL, buckets.toArray(BucketView[]::new)), 40);

    assertThat(rated.steps())
        .extracting(step -> ((FromAllowance) step).bucket())
        .containsExactly(id(2), id(3), id(4), id(5));
  }

  @Test
  void aBucketPaysFromItsFirstMomentUntilJustBeforeItsLast() {
    assertThat(paysAt(NOW, NOW.plusNanos(1))).isTrue();
    assertThat(paysAt(NOW.minusNanos(1), NOW)).isFalse();
    assertThat(paysAt(NOW.plusNanos(1), Instant.MAX)).isFalse();
  }

  @Test
  void aBucketOfAnotherGroupPaysNothingAndIsNotCounted() {
    Rated rated = rated(at(VOICE, calls(), 0, Money.BILL, bytes(1, 1_000), cap("0", "0")), 1);

    assertThat(rated.steps()).containsExactly(new OnTheBill(1, 2, money("0.090000"), 0, 1));
    assertThat(rated.counted()).isEmpty();
  }

  @Test
  void anEmptyBucketIsNotNamed() {
    Rated rated = rated(at(HOME_DATA, home(), 0, Money.BILL, bytes(1, 0), bytes(2, 5)), 5);

    assertThat(rated.steps()).containsExactly(new FromAllowance(id(2), 5, 5, 0));
  }

  @Test
  void aLimitThatHasEndedDoesNotStopAnything() {
    Limit ended =
        new Limit(
            CAP,
            Limit.Kind.CAP,
            Set.of(ROAMING_DATA),
            NOW.minusSeconds(10),
            NOW,
            BigDecimal.ONE,
            BigDecimal.ONE,
            BigDecimal.ZERO,
            false);

    Rated rated = rated(at(ROAMING_DATA, roaming(), 0, Money.BILL, ended), 1);

    assertThat(rated.net()).hasToString("0.002000");
    assertThat(rated.counted()).isEmpty();
  }

  @Test
  void theWalletPaysWholeStepsWithTheirTax() {
    Rated rated = rated(at(HOME_DATA, home(), 0, wallet("0.0025")), 300_000);

    assertThat(rated.steps())
        .containsExactly(
            new FromWallet(WALLET, 204_800, 2, money("0.002000"), money("0.002400"), 0, 204_800),
            new Unfunded(95_200, Shortage.FUNDS, money("0.001000")));
    assertThat(((FromWallet) rated.steps().getFirst()).tax()).hasToString("0.000400");
    assertThat(rated.fromWallet()).hasToString("0.002400");
  }

  @Test
  void anEmptyWalletStillGivesTheRestOfAStepThatIsPaid() {
    Rated rated = rated(at(HOME_DATA, home(), 102_300, wallet("0")), 200);

    assertThat(rated.steps())
        .containsExactly(
            new FromWallet(WALLET, 100, 0, money("0.000000"), money("0.000000"), 102_300, 102_400),
            new Unfunded(100, Shortage.FUNDS, money("0.001000")));
  }

  @Test
  void aWalletBelowTheMinimumPaysNoSecond() {
    Rated rated = rated(at(VOICE, calls(), 0, wallet("0.107999")), 10);

    assertThat(rated.steps()).containsExactly(new Unfunded(10, Shortage.FUNDS, money("0.090000")));
    assertThat(rated.counter().units()).isZero();
  }

  @Test
  void theStricterObstacleNamesTheReasonAndATieIsTheCap() {
    assertThat(reasonWith("0.0012", "50", "0")).isEqualTo(Shortage.FUNDS);
    assertThat(reasonWith("0.0048", "50", "49.998")).isEqualTo(Shortage.CAP);
    assertThat(reasonWith("0.0024", "50", "49.998")).isEqualTo(Shortage.CAP);
  }

  @Test
  void whatOtherSessionsHoldOnTheCapIsNotFree() {
    Limit held =
        new Limit(
            CAP,
            Limit.Kind.CAP,
            Set.of(ROAMING_DATA),
            NOW,
            Instant.MAX,
            money("50"),
            money("49"),
            money("0.998"),
            false);

    Rated rated = rated(at(ROAMING_DATA, roaming(), 0, Money.BILL, held), 204_800);

    assertThat(rated.net()).hasToString("0.002000");
    assertThat(rated.unfunded()).contains(new Unfunded(102_400, Shortage.CAP, money("0.002000")));
  }

  @Test
  void theCreditLimitStopsNothingThatHasHappened() {
    Rated rated = rated(at(HOME_DATA, home(), 0, Money.BILL, credit("1", "5")), 1);

    assertThat(rated.unfunded()).isEmpty();
    assertThat(rated.counted().getFirst())
        .isEqualTo(
            new Counted(Scenes.CREDIT, money("0.001000"), money("5.000000"), money("5.001000")));
  }

  @Test
  void theLargestUsageIsExact() {
    Rated rated = rated(at(HOME_DATA, home(), LARGEST, Money.BILL), LARGEST);

    assertThat(rated.net()).hasToString("87960930.222000");
  }

  @Test
  void aThousandSmallBucketsTakeLessThanAMillisecond() {
    BucketView[] buckets =
        IntStream.range(0, 1_000)
            .mapToObj(place -> bytes(1_000 + place, 10))
            .toArray(BucketView[]::new);
    RatingInput input = new RatingInput(at(HOME_DATA, home(), 0, Money.BILL, buckets), 20_000);
    long[] taken =
        IntStream.range(0, 2_000)
            .mapToLong(
                round -> {
                  long before = System.nanoTime();
                  RatingKernel.rate(input);
                  return System.nanoTime() - before;
                })
            .skip(1_000)
            .sorted()
            .toArray();

    assertThat(Duration.ofNanos(taken[taken.length / 2])).isLessThan(Duration.ofMillis(1));
  }

  private static Allowance bucket(long number, Instant until, int priority) {
    return new Allowance(
        id(number), UsageUnit.BYTES, Set.of(HOME_DATA), NOW, until, priority, 10, false);
  }

  private static boolean paysAt(Instant from, Instant until) {
    Allowance bucket =
        new Allowance(id(1), UsageUnit.BYTES, Set.of(HOME_DATA), from, until, 1, 10, false);
    return rated(at(HOME_DATA, home(), 0, Money.BILL, bucket), 1).steps().getFirst()
        instanceof FromAllowance;
  }

  private static Shortage reasonWith(String wallet, String limit, String used) {
    return rated(at(HOME_DATA, home(), 0, wallet(wallet), cap(limit, used)), LARGEST)
        .unfunded()
        .orElseThrow()
        .reason();
  }
}
