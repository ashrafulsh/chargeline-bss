package dev.chargeline.commerce.domain;

import static dev.chargeline.commerce.domain.Lines.CUT;
import static dev.chargeline.commerce.domain.Lines.FIELD_20;
import static dev.chargeline.commerce.domain.Lines.NOW;
import static dev.chargeline.commerce.domain.Lines.START;
import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.commerce.domain.LineItem.Offer;
import dev.chargeline.commerce.domain.LineRules.Buyer;
import dev.chargeline.commerce.domain.LineRules.Parts;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class LineRulesTest {

  private static final Buyer MIRA =
      new Buyer(AccountKind.POSTPAID, CustomerSegment.CONSUMER, SalesChannel.STAFF);
  private static final Parts MOBILE = new Parts(UUID.randomUUID(), UUID.randomUUID(), null);

  @ParameterizedTest
  @CsvSource({
    "POSTPAID, POSTPAID, ''",
    "POSTPAID, BROADBAND, ''",
    "POSTPAID, PREPAID, offer.wrong-kind /offeringVersionId",
    "POSTPAID, ADDON, offer.wrong-kind /offeringVersionId",
    "PREPAID, PREPAID, ''",
    "PREPAID, POSTPAID, offer.wrong-kind /offeringVersionId",
    "PREPAID, BROADBAND, offer.wrong-kind /offeringVersionId"
  })
  void anAccountTakesTheOffersOfItsKind(AccountKind account, OfferKind offer, String fault) {
    Buyer buyer = new Buyer(account, CustomerSegment.CONSUMER, SalesChannel.STAFF);
    Parts parts = offer == OfferKind.BROADBAND ? new Parts(null, null, "FTTH-1") : MOBILE;

    assertThat(texts(LineRules.onANewLine(version(offer), parts, buyer, NOW))).isEqualTo(fault);
  }

  @Test
  void onlyWhatIsOnSaleForThisBuyerIsSold() {
    String refused = "offer.not-sellable /offeringVersionId";

    assertThat(texts(LineRules.onANewLine(null, MOBILE, MIRA, NOW))).isEqualTo(refused);
    assertThat(texts(newLine(version(OfferKind.POSTPAID), MIRA, START.minusMillis(1))))
        .isEqualTo(refused);
    assertThat(texts(newLine(version(OfferKind.POSTPAID), MIRA, START))).isEmpty();
    assertThat(texts(newLine(version(OfferKind.POSTPAID), MIRA, CUT))).isEqualTo(refused);
    assertThat(
            texts(
                newLine(
                    version(OfferKind.POSTPAID),
                    new Buyer(AccountKind.POSTPAID, CustomerSegment.BUSINESS, SalesChannel.STAFF),
                    NOW)))
        .isEqualTo(refused);
    assertThat(
            texts(
                newLine(
                    version(OfferKind.POSTPAID),
                    new Buyer(
                        AccountKind.POSTPAID, CustomerSegment.CONSUMER, SalesChannel.SELF_CARE),
                    NOW)))
        .isEqualTo(refused);
  }

  @Test
  void aMobileLineHasANumberAndACardABroadbandLineItsAccess() {
    assertThat(texts(parts(OfferKind.POSTPAID, new Parts(null, null, "FTTH-1"))))
        .isEqualTo("number.missing /numberId, sim.missing /simId, access.not-needed /accessRef");
    assertThat(texts(parts(OfferKind.BROADBAND, MOBILE)))
        .isEqualTo("access.missing /accessRef, number.not-needed /numberId, sim.not-needed /simId");
  }

  @ParameterizedTest
  @ValueSource(strings = {"", " ", "FTTH 1", "ä", "12345678901234567890123456789012345678901"})
  void anAccessHasASimpleName(String access) {
    assertThat(texts(parts(OfferKind.BROADBAND, new Parts(null, null, access))))
        .isEqualTo("access.invalid /accessRef");
  }

  @Test
  void theLongestAccessNameIsAllowed() {
    assertThat(parts(OfferKind.BROADBAND, new Parts(null, null, "A".repeat(39) + "-"))).isEmpty();
  }

  @Test
  void aPlanChangesToAnotherOneOfTheSameKind() {
    Offer broadband =
        new Offer(UUID.randomUUID(), "LK-BB-250", OfferKind.BROADBAND, "Fibre", List.of());
    OfferVersion same = version(OfferKind.POSTPAID, FIELD_20.versionId());

    assertThat(texts(LineRules.onAPlanChange(version(OfferKind.POSTPAID), FIELD_20, MIRA, NOW)))
        .isEmpty();
    assertThat(texts(LineRules.onAPlanChange(same, FIELD_20, MIRA, NOW)))
        .isEqualTo("offer.same /offeringVersionId");
    assertThat(texts(LineRules.onAPlanChange(version(OfferKind.BROADBAND), FIELD_20, MIRA, NOW)))
        .isEqualTo("offer.wrong-kind /offeringVersionId");
    assertThat(texts(LineRules.onAPlanChange(version(OfferKind.BROADBAND), broadband, MIRA, NOW)))
        .isEmpty();
    assertThat(texts(LineRules.onAPlanChange(version(OfferKind.ADDON), FIELD_20, MIRA, NOW)))
        .isEqualTo("offer.wrong-kind /offeringVersionId");
  }

  @Test
  void anOfferThatIsNotOnSaleIsNamedAlsoForALineThatIsOver() {
    assertThat(texts(LineRules.onAPlanChange(version(OfferKind.POSTPAID), null, MIRA, NOW)))
        .isEmpty();
    assertThat(texts(LineRules.onAPlanChange(null, null, MIRA, NOW)))
        .isEqualTo("offer.not-sellable /offeringVersionId");
  }

  @Test
  void anAddOnIsAnAddOn() {
    assertThat(texts(LineRules.onAnAddOn(version(OfferKind.ADDON), MIRA, NOW))).isEmpty();
    assertThat(texts(LineRules.onAnAddOn(version(OfferKind.POSTPAID), MIRA, NOW)))
        .isEqualTo("offer.wrong-kind /offeringVersionId");
  }

  @Test
  void aLineEndsTodayOrLaterAndWithinAYear() {
    LocalDate today = LocalDate.of(2027, 1, 16);

    assertThat(LineRules.onAnEnd(null, today)).isEmpty();
    assertThat(LineRules.onAnEnd(today, today)).isEmpty();
    assertThat(LineRules.onAnEnd(today.plusYears(1), today)).isEmpty();
    assertThat(texts(LineRules.onAnEnd(today.minusDays(1), today))).isEqualTo("on.past /on");
    assertThat(texts(LineRules.onAnEnd(today.plusYears(1).plusDays(1), today)))
        .isEqualTo("on.too-late /on");
  }

  private static List<Fault> newLine(OfferVersion version, Buyer buyer, Instant now) {
    return LineRules.onANewLine(version, MOBILE, buyer, now);
  }

  private static List<Fault> parts(OfferKind kind, Parts parts) {
    return LineRules.onANewLine(version(kind), parts, MIRA, NOW);
  }

  private static String texts(List<Fault> faults) {
    return String.join(
        ", ", faults.stream().map(fault -> fault.code() + " " + fault.pointer()).toList());
  }

  private static OfferVersion version(OfferKind kind) {
    return version(kind, UUID.randomUUID());
  }

  private static OfferVersion version(OfferKind kind, UUID id) {
    return new OfferVersion(
        id,
        UUID.randomUUID(),
        "LK-X",
        kind,
        1,
        OfferVersion.State.PUBLISHED,
        2,
        "EUR",
        OfferTerms.named("X").startingAt(START),
        CUT,
        "somebody",
        START,
        null);
  }
}
