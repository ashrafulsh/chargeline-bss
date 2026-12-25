package dev.chargeline.rating;

import static dev.chargeline.rating.Scenes.NOW;
import static dev.chargeline.rating.Scenes.id;
import static dev.chargeline.rating.Scenes.money;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.stream.Stream;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class RefusedValuesTest {

  private static final long TOO_MANY = (1L << 53) + 1;
  private static final Situation HOME =
      Scenes.at(RatingGroup.HOME_DATA, Scenes.home(), 0, Money.BILL);

  @ParameterizedTest(name = "{0}")
  @MethodSource("wrong")
  void refuses(String what, ThrowingCallable made) {
    assertThatIllegalArgumentException().as(what).isThrownBy(made);
  }

  static Stream<Arguments> wrong() {
    return Stream.of(
        no("negative usage", () -> new RatingInput(HOME, -1)),
        no("usage above 2^53", () -> new RatingInput(HOME, TOO_MANY)),
        no("the largest long", () -> new RatingInput(HOME, Long.MAX_VALUE)),
        no("negative counter", () -> counter(-1)),
        no("counter above 2^53 and a report", () -> counter(2 * TOO_MANY)),
        no("no step", () -> price(0, 0, "1")),
        no("step above 2^53", () -> price(0, TOO_MANY, "1")),
        no("negative minimum", () -> price(-30, 30, "1")),
        no("minimum above 2^53", () -> price(TOO_MANY + 1, 2, "1")),
        no("minimum inside a step", () -> price(45, 30, "1")),
        no("negative price", () -> price(0, 1, "-0.1")),
        no("price of seven digits", () -> price(0, 1, "0.0000001")),
        no("negative tax", () -> PriceRule.of(id(1), 0, 1, BigDecimal.ONE, money("-0.1"))),
        no(
            "gross below net",
            () -> new PriceRule(id(1), 0, 1, BigDecimal.ONE, new BigDecimal("0.9"))),
        no("counter of another price", () -> new Tariff(Scenes.home(), new Counter(key(1), 0))),
        no("negative wallet", () -> Scenes.wallet("-0.01")),
        no("negative allowance", () -> allowance(-1, UsageUnit.BYTES, NOW.plusSeconds(1))),
        no("allowance above 2^53", () -> allowance(TOO_MANY, UsageUnit.BYTES, Instant.MAX)),
        no("allowance of seconds for data", () -> allowance(1, UsageUnit.SECONDS, Instant.MAX)),
        no("allowance that never holds", () -> allowance(1, UsageUnit.BYTES, NOW)),
        no("negative limit", () -> Scenes.cap("-1", "0")),
        no("negative use of a limit", () -> Scenes.cap("1", "-1")),
        no("limit that never holds", RefusedValuesTest::endedLimit),
        no("one bucket twice", RefusedValuesTest::twice),
        no("nothing requested", () -> new QuotaInput(HOME, OptionalLong.of(0), 0)),
        no("too much requested", () -> new QuotaInput(HOME, OptionalLong.of(TOO_MANY), 0)),
        no("fewer than no sessions", () -> new QuotaInput(HOME, OptionalLong.empty(), -1)),
        no("quota without a price family", RefusedValuesTest::zeroRated));
  }

  @Test
  void aSituationKeepsItsBuckets() {
    List<BucketView> given = new ArrayList<>(List.of(Scenes.bytes(1, 10)));
    Situation situation = with(given);
    given.clear();

    assertThat(situation.buckets()).hasSize(1);
  }

  @Test
  void theLargestValuesAreTaken() {
    assertThat(new RatingInput(HOME, TOO_MANY - 1).units()).isEqualTo(TOO_MANY - 1);
    assertThat(price(TOO_MANY - 1, TOO_MANY - 1, "0").step()).isEqualTo(TOO_MANY - 1);
    assertThat(allowance(TOO_MANY - 1, UsageUnit.BYTES, Instant.MAX).available())
        .isEqualTo(TOO_MANY - 1);
    assertThat(new QuotaInput(HOME, OptionalLong.of(1), 0).requested()).hasValue(1);
  }

  @Test
  void taxIsRoundedHalfUpOnTheStepAndOnAFixedPrice() {
    assertThat(PriceRule.of(id(1), 0, 1, money("0.000005"), money("0.1")).gross())
        .hasToString("0.000006");
    assertThat(PriceRule.of(id(1), 0, 1, money("0.000004"), money("0.1")).gross())
        .hasToString("0.000004");
    assertThat(Rounding.fixedGross(money("4.99"), money("0.20"), 2)).hasToString("5.99");
    assertThat(Rounding.fixedGross(money("0.25"), money("0.10"), 2)).hasToString("0.28");
  }

  private static Arguments no(String what, ThrowingCallable made) {
    return Arguments.of(what, made);
  }

  private static CounterKey key(long number) {
    return new CounterKey(id(number));
  }

  private static Counter counter(long units) {
    return new Counter(key(9), units);
  }

  private static PriceRule price(long minimum, long step, String net) {
    return PriceRule.of(id(9), minimum, step, money(net), BigDecimal.ZERO);
  }

  private static Allowance allowance(long available, UsageUnit unit, Instant until) {
    return new Allowance(
        id(1), unit, Set.of(RatingGroup.HOME_DATA), NOW, until, 1, available, false);
  }

  private static void endedLimit() {
    new Limit(
        id(3),
        Limit.Kind.CAP,
        Set.of(RatingGroup.HOME_DATA),
        NOW,
        NOW,
        BigDecimal.ONE,
        BigDecimal.ZERO,
        BigDecimal.ZERO,
        false);
  }

  private static void twice() {
    with(List.of(Scenes.bytes(3, 1), Scenes.cap("1", "0")));
  }

  private static Situation with(List<BucketView> buckets) {
    return new Situation(RatingGroup.HOME_DATA, NOW, Optional.empty(), Money.BILL, buckets);
  }

  private static void zeroRated() {
    new QuotaInput(
        Scenes.at(RatingGroup.ZERO_RATED, Scenes.home(), 0, Money.BILL), OptionalLong.empty(), 0);
  }
}
