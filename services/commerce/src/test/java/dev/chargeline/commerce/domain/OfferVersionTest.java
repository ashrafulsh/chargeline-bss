package dev.chargeline.commerce.domain;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.commerce.domain.OfferTerms.Allowance;
import dev.chargeline.commerce.domain.OfferTerms.FixedPrice;
import dev.chargeline.commerce.domain.OfferTerms.UsagePrice;
import dev.chargeline.commerce.domain.OfferVersion.Grant;
import dev.chargeline.commerce.domain.OfferVersion.Price;
import dev.chargeline.commerce.domain.OfferVersion.PriceKind;
import dev.chargeline.commerce.domain.OfferVersion.Sale;
import dev.chargeline.commerce.domain.OfferVersion.State;
import dev.chargeline.commerce.domain.OfferVersion.Validity;
import dev.chargeline.commerce.domain.UsageGroup.Unit;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class OfferVersionTest {

  private static final Instant FROM = Instant.parse("2027-01-15T10:00:00Z");
  private static final Instant TO = FROM.plusSeconds(60);

  private static final OfferTerms TERMS =
      new OfferTerms(
          "Field 20",
          "",
          "MB-50",
          FROM,
          List.of(SalesChannel.STAFF),
          List.of(CustomerSegment.CONSUMER),
          List.of(),
          new FixedPrice(new BigDecimal("20.00"), "DEMO-STD"),
          new FixedPrice(new BigDecimal("5.00"), "DEMO-ZERO"),
          List.of(new UsagePrice(30, new BigDecimal("0.045"), 30, 60, "DEMO-STD")),
          List.of(
              new Allowance(List.of(10, 20), 500, true, false),
              new Allowance(List.of(40), 100, false, true)));

  @Test
  void aVersionIsOnSaleFromItsStartUntilTheNextOne() {
    assertThat(Sale.of(State.PUBLISHED, FROM, TO, FROM.minusMillis(1))).isEqualTo(Sale.PLANNED);
    assertThat(Sale.of(State.PUBLISHED, FROM, TO, FROM)).isEqualTo(Sale.ON_SALE);
    assertThat(Sale.of(State.PUBLISHED, FROM, TO, TO)).isEqualTo(Sale.ENDED);
    assertThat(Sale.of(State.PUBLISHED, FROM, null, TO)).isEqualTo(Sale.ON_SALE);
    assertThat(Sale.of(State.DRAFT, FROM, null, TO)).isNull();
    assertThat(Sale.of(State.RETIRED, FROM, null, TO)).isNull();
  }

  @Test
  void everyPriceKeepsItsUnit() {
    assertThat(OfferVersion.pricesOf(TERMS))
        .containsExactly(
            new Price(
                PriceKind.RECURRING, null, null, new BigDecimal("20.00"), null, null, "DEMO-STD"),
            new Price(
                PriceKind.ONE_TIME, null, null, new BigDecimal("5.00"), null, null, "DEMO-ZERO"),
            new Price(
                PriceKind.USAGE, 30, Unit.SECOND, new BigDecimal("0.045"), 30L, 60L, "DEMO-STD"));
    assertThat(OfferVersion.pricesOf(OfferTerms.named("Free"))).isEmpty();
  }

  @Test
  void theAllowanceOfAnAddOnIsUsedBeforeTheOneOfTheMainOffer() {
    assertThat(OfferVersion.grantsOf(OfferKind.POSTPAID, TERMS))
        .containsExactly(
            new Grant(List.of(10, 20), Unit.BYTE, 500, Validity.CYCLE, 20, true, false),
            new Grant(List.of(40), Unit.MESSAGE, 100, Validity.CYCLE, 20, false, true));
    assertThat(OfferVersion.grantsOf(OfferKind.ADDON, TERMS))
        .allSatisfy(
            grant -> {
              assertThat(grant.validity()).isEqualTo(Validity.ADDON_CYCLE);
              assertThat(grant.priority()).isEqualTo(10);
            });
  }

  @Test
  void aCurrencyKnowsItsDigits() {
    assertThat(OfferVersion.digitsOf("EUR")).isEqualTo(2);
    assertThat(OfferVersion.digitsOf("JPY")).isZero();
  }
}
