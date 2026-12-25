package dev.chargeline.rating;

import static dev.chargeline.rating.RatingGroup.FIXED_DATA;
import static dev.chargeline.rating.RatingGroup.HOME_DATA;
import static dev.chargeline.rating.RatingGroup.ROAMING_DATA;
import static dev.chargeline.rating.RatingGroup.SMS;
import static dev.chargeline.rating.RatingGroup.VOICE;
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
import static dev.chargeline.rating.Scenes.roaming;
import static dev.chargeline.rating.Scenes.wallet;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.OptionalLong;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class QuotaPolicyTest {

  private static final long MIB = 1_048_576;
  private static final long GIB = 1_024 * MIB;

  @ParameterizedTest
  @CsvSource({
    "HOME_DATA,104857600",
    "ROAMING_DATA,5242880",
    "VOICE,300",
    "SMS,1",
    "FIXED_DATA,1073741824"
  })
  void everyGroupHasItsDefault(RatingGroup group, long expected) {
    PriceRule free = PriceRule.of(PRICE, 0, 1, BigDecimal.ZERO, BigDecimal.ZERO);

    Grant grant = grant(at(group, free, 0, Money.BILL), 0);

    assertThat(grant.units()).isEqualTo(expected);
    assertThat(grant.threshold()).isEqualTo(expected / 5);
    assertThat(grant.isLast()).isFalse();
    assertThat(grant.holds()).isEmpty();
  }

  @Test
  void homeDataIsGivenInLargePartsWhileAGibibyteIsLeft() {
    assertThat(grant(poor(bytes(1, GIB)), 0).units()).isEqualTo(100 * MIB);
    assertThat(grant(poor(bytes(1, GIB - 1)), 0).units()).isEqualTo(10 * MIB);
  }

  @Test
  void aRequestIsServedUpToTheDefault() {
    Situation situation = at(ROAMING_DATA, roaming(), 0, Money.BILL);

    assertThat(((Grant) decide(situation, OptionalLong.of(1_000), 0)).units()).isEqualTo(1_000);
    assertThat(((Grant) decide(situation, OptionalLong.of(6 * MIB), 0)).units()).isEqualTo(5 * MIB);
  }

  @Test
  void theAllowanceIsHeldFirstAndMoneyForTheRest() {
    Grant grant = grant(at(HOME_DATA, home(), 0, wallet("1"), bytes(1, 10 * MIB - 1)), 0);

    assertThat(grant.units()).isEqualTo(10 * MIB);
    assertThat(grant.holds())
        .containsExactly(
            new UnitHold(id(1), 10 * MIB - 1), new MoneyHold(WALLET, money("0.001200")));
  }

  @Test
  void aSharedBucketIsDividedAndMoneyWaitsUntilItIsEmpty() {
    Grant grant = grant(at(HOME_DATA, home(), 0, wallet("5"), shared(8 * MIB)), 2);

    assertThat(grant.units()).isEqualTo(4 * MIB);
    assertThat(grant.holds()).containsExactly(new UnitHold(id(1), 4 * MIB));
    assertThat(grant.isLast()).isFalse();
  }

  @Test
  void moneyWaitsAlsoWhenTheLastOfASharedBucketIsTaken() {
    Grant grant = grant(at(HOME_DATA, home(), 0, wallet("5"), shared(5 * MIB)), 0);

    assertThat(grant.holds()).containsExactly(new UnitHold(id(1), 5 * MIB));
    assertThat(grant.isLast()).isFalse();
  }

  @Test
  void theLastGrantSaysWhatStopsTheNextOne() {
    Limit nearlyFull = cap("50", "49.9");

    assertThat(grant(at(ROAMING_DATA, roaming(), 0, wallet("20"), nearlyFull), 0).endedBy())
        .contains(Shortage.CAP);
    assertThat(grant(at(ROAMING_DATA, roaming(), 0, wallet("0.05"), nearlyFull), 0).endedBy())
        .contains(Shortage.FUNDS);
  }

  @Test
  void aShareIsAtLeastAMebibyteWhileThatMuchIsLeft() {
    assertThat(grant(poor(shared(3 * MIB)), 10).units()).isEqualTo(MIB);
    assertThat(grant(poor(shared(MIB)), 10).units()).isEqualTo(MIB);
    assertThat(grant(poor(shared(MIB - 6)), 10).units()).isEqualTo((MIB - 6) / 10);
    assertThat(grant(poor(shared(3)), 10).units()).isEqualTo(1);
  }

  @Test
  void aBucketOfOneLineIsNotDivided() {
    assertThat(grant(poor(bytes(1, 5 * MIB)), 4).units()).isEqualTo(5 * MIB);
  }

  @Test
  void theFirstSessionAloneGetsTheWholeShare() {
    assertThat(grant(poor(shared(15 * MIB)), 0).units()).isEqualTo(10 * MIB);
    assertThat(grant(poor(shared(5 * MIB)), 1).units()).isEqualTo(5 * MIB);
  }

  @Test
  void aCallThatCannotPayItsMinimumGetsNoQuota() {
    assertThat(decide(at(VOICE, calls(), 0, wallet("0.107999")), OptionalLong.empty(), 0))
        .isEqualTo(new Refusal(Shortage.FUNDS));
    assertThat(grant(at(VOICE, calls(), 0, wallet("0.108")), 0).units()).isEqualTo(60);
  }

  @Test
  void aCapThatWasLiftedStopsNothingAndIsHeldAllTheSame() {
    Limit lifted =
        new Limit(
            Scenes.CAP,
            Limit.Kind.CAP,
            Set.of(ROAMING_DATA),
            NOW,
            Instant.MAX,
            BigDecimal.ONE,
            BigDecimal.TWO,
            BigDecimal.ZERO,
            true);

    Grant grant = grant(at(ROAMING_DATA, roaming(), 0, Money.BILL, lifted), 0);

    assertThat(grant.units()).isEqualTo(5 * MIB);
    assertThat(grant.holds()).containsExactly(new MoneyHold(Scenes.CAP, money("0.104000")));
  }

  @Test
  void theReasonOfARefusalIsTheCapBeforeTheCreditBeforeTheWallet() {
    assertThat(refusal(at(HOME_DATA, home(), 0, wallet("0"), cap("1", "1"), credit("1", "1"))))
        .isEqualTo(Shortage.CAP);
    assertThat(refusal(at(HOME_DATA, home(), 0, wallet("0"), credit("1", "1"))))
        .isEqualTo(Shortage.CREDIT);
  }

  @Test
  void theRestOfAPaidStepIsGrantedForNothing() {
    Grant grant = grant(at(HOME_DATA, home(), 102_300, wallet("0")), 0);

    assertThat(grant.units()).isEqualTo(100);
    assertThat(grant.threshold()).isEqualTo(20);
    assertThat(grant.holds()).isEmpty();
    assertThat(grant.isLast()).isTrue();
  }

  @Test
  void aMissingPriceIsToldAsSuch() {
    assertThat(decide(Scenes.withoutPrice(SMS), OptionalLong.empty(), 0))
        .isEqualTo(new NoPrice(SMS));
  }

  @Test
  void broadbandWithoutAPriceForUseHasNoEnd() {
    PriceRule free = PriceRule.of(PRICE, 0, 1, BigDecimal.ZERO, BigDecimal.ZERO);

    assertThat(grant(at(FIXED_DATA, free, 0, Money.BILL, credit("0", "0")), 9).units())
        .isEqualTo(GIB);
  }

  private static Situation poor(Allowance bucket) {
    return at(HOME_DATA, home(), 0, wallet("0"), bucket);
  }

  private static Allowance shared(long available) {
    return new Allowance(
        id(1), UsageUnit.BYTES, Set.of(HOME_DATA), NOW, Instant.MAX, 1, available, true);
  }

  private static QuotaDecision decide(Situation situation, OptionalLong requested, int others) {
    return QuotaPolicy.decide(new QuotaInput(situation, requested, others));
  }

  private static Grant grant(Situation situation, int others) {
    return (Grant) decide(situation, OptionalLong.empty(), others);
  }

  private static Shortage refusal(Situation situation) {
    return ((Refusal) decide(situation, OptionalLong.empty(), 0)).shortage();
  }
}
