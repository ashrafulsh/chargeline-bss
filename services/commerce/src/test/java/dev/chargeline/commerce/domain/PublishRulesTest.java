package dev.chargeline.commerce.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

import dev.chargeline.commerce.domain.OfferRules.Surroundings;
import dev.chargeline.commerce.domain.OfferTerms.Allowance;
import dev.chargeline.commerce.domain.OfferTerms.FixedPrice;
import dev.chargeline.commerce.domain.OfferTerms.UsagePrice;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class PublishRulesTest {

  private static final Instant NOW = Instant.parse("2027-01-15T10:00:00Z");
  private static final String TAX = "DEMO-STD";

  private static final class Draft {

    private String code = "LK-POST-20";
    private OfferKind kind = OfferKind.POSTPAID;
    private String name = "Field 20";
    private String speed = "MB-50";
    private Instant from = NOW;
    private Instant newestStart;
    private List<SalesChannel> channels = List.of(SalesChannel.STAFF);
    private List<CustomerSegment> segments = List.of(CustomerSegment.CONSUMER);
    private List<String> requires = List.of();
    private FixedPrice monthly = price("20.00");
    private List<UsagePrice> usage =
        List.of(new UsagePrice(30, new BigDecimal("0.045"), 30, 60, TAX));
    private List<Allowance> allowances = List.of(new Allowance(List.of(30), 18_000, false, false));

    private List<Fault> faults() {
      return OfferRules.onPublishing(
          code,
          kind,
          new OfferTerms(
              name,
              "",
              speed,
              from,
              channels,
              segments,
              requires,
              monthly,
              null,
              usage,
              allowances),
          new Surroundings(NOW, 2, newestStart, Set.of("LK-POST-35"), Set.of(TAX)));
    }

    private Draft with(Consumer<Draft> change) {
      change.accept(this);
      return this;
    }
  }

  static Stream<Arguments> invalidDrafts() {
    return Stream.of(
        draft(
            "nothing filled in",
            draft -> {
              draft.code = "field 20";
              draft.name = " ";
            },
            "code.invalid /code",
            "name.missing /name"),
        draft(
            "no price at all",
            draft -> {
              draft.monthly = null;
              draft.usage = List.of();
              draft.allowances = List.of();
            },
            "price.missing /monthlyPrice"),
        draft(
            "allowance without a price for afterwards",
            draft -> draft.usage = List.of(),
            "allowance.unpriced /allowances/0"),
        draft(
            "seven digits after the point",
            draft -> draft.usage = List.of(usage("0.0000001")),
            "price.scale /usagePrices/0/amount"),
        draft(
            "a cent has no tenth",
            draft -> draft.monthly = price("20.005"),
            "price.digits /monthlyPrice/amount"),
        draft(
            "below zero and beyond every price",
            draft -> {
              draft.monthly = price("-1");
              draft.usage = List.of(usage("1e10"));
            },
            "price.negative /monthlyPrice/amount",
            "price.too-large /usagePrices/0/amount"),
        draft(
            "started more than five minutes ago",
            draft -> draft.from = NOW.minusSeconds(301),
            "sellable-from.past /sellableFrom"),
        draft(
            "not later than the published version",
            draft -> draft.newestStart = NOW,
            "sellable-from.overlaps /sellableFrom"),
        draft(
            "add-on that names no offer",
            draft -> {
              draft.kind = OfferKind.ADDON;
              draft.speed = null;
            },
            "requires.missing /requiresCodes"),
        draft(
            "needs itself and an offer that is not there",
            draft -> draft.requires = List.of("LK-POST-20", "LK-NONE", "LK-POST-35"),
            "requires.self /requiresCodes",
            "requires.unknown /requiresCodes"),
        draft(
            "sold nowhere to nobody without a speed",
            draft -> {
              draft.channels = List.of();
              draft.segments = List.of();
              draft.speed = null;
            },
            "channels.missing /channels",
            "segments.missing /segments",
            "speed-profile.missing /speedProfile"),
        draft(
            "data and calls in one allowance, tax nobody knows",
            draft -> {
              draft.monthly = new FixedPrice(BigDecimal.TEN, "VAT");
              draft.allowances = List.of(new Allowance(List.of(10, 30), 10, false, true));
            },
            "tax-category.unknown /monthlyPrice/taxCategory",
            "allowance.mixed-units /allowances/0/ratingGroups"));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource
  void invalidDrafts(String name, Consumer<Draft> change, List<String> expected) {
    List<Fault> faults = new Draft().with(change).faults();

    assertThat(faults)
        .extracting(fault -> fault.code() + " " + fault.pointer())
        .containsExactlyElementsOf(expected);
    assertThat(faults).allSatisfy(fault -> assertThat(fault.detail()).isNotBlank());
  }

  @Test
  void aWholeDraftHasNoFault() {
    assertThat(new Draft().faults()).isEmpty();
    assertThat(new Draft().with(draft -> draft.from = null).faults()).isEmpty();
    assertThat(new Draft().with(draft -> draft.from = NOW.minusSeconds(300)).faults()).isEmpty();
    assertThat(new Draft().with(draft -> draft.requires = List.of("LK-POST-35")).faults())
        .isEmpty();
  }

  @Test
  void zeroMeansFreeAndIsAPrice() {
    assertThat(
            new Draft()
                .with(
                    draft -> {
                      draft.monthly = null;
                      draft.usage = List.of(usage("0"));
                    })
                .faults())
        .isEmpty();
  }

  @Test
  void anAllowanceThatStopsWhenEmptyNeedsNoPrice() {
    assertThat(
            new Draft()
                .with(
                    draft -> {
                      draft.usage = List.of();
                      draft.allowances = List.of(new Allowance(List.of(30), 10, false, true));
                    })
                .faults())
        .isEmpty();
  }

  @Test
  void anUnfinishedDraftCanBeSavedButNotWhatCannotBeStored() {
    assertThat(OfferRules.onSaving(OfferTerms.named(""), Set.of(TAX))).isEmpty();

    OfferTerms impossible =
        new OfferTerms(
            "n".repeat(81),
            "d".repeat(501),
            "MB-1",
            null,
            List.of(),
            List.of(),
            List.of("lk-post-35"),
            null,
            price("-1"),
            List.of(
                new UsagePrice(30, BigDecimal.ONE, 0, -1, TAX),
                new UsagePrice(30, BigDecimal.ONE, 1, 0, TAX),
                new UsagePrice(31, BigDecimal.ONE, 1, 0, TAX)),
            List.of(
                new Allowance(List.of(), 0, false, true),
                new Allowance(List.of(10), 1_000_000_000_000_001L, false, true)));
    assertThat(OfferRules.onSaving(impossible, Set.of(TAX)))
        .extracting(fault -> fault.code() + " " + fault.pointer())
        .containsExactly(
            "name.too-long /name",
            "description.too-long /description",
            "speed-profile.unknown /speedProfile",
            "requires.invalid /requiresCodes",
            "price.negative /oneTimePrice/amount",
            "usage.step /usagePrices/0/stepUnits",
            "usage.minimum /usagePrices/0/minimumUnits",
            "usage.twice /usagePrices/1/ratingGroup",
            "rating-group.unknown /usagePrices/2/ratingGroup",
            "allowance.group-missing /allowances/0/ratingGroups",
            "allowance.amount /allowances/0/amount",
            "allowance.amount /allowances/1/amount");
  }

  @Test
  void theMinimumIsAWholeNumberOfSteps() {
    assertThat(
            new Draft()
                .with(
                    draft ->
                        draft.usage =
                            List.of(new UsagePrice(30, new BigDecimal("0.045"), 30, 45, TAX)))
                .faults())
        .extracting(Fault::code)
        .containsExactly("usage.minimum");
  }

  @Test
  void aNewOfferHasACodeAndANameAndCanBeStored() {
    assertThat(codes(OfferRules.onCreating("LK-POST-20", OfferTerms.named("Field 20")))).isEmpty();
    assertThat(codes(OfferRules.onCreating("field", OfferTerms.named(" "))))
        .containsExactly("code.invalid", "name.missing");
    assertThat(codes(OfferRules.onCreating("LK-POST-20", OfferTerms.named("n".repeat(81)))))
        .containsExactly("name.too-long");
  }

  @Test
  void theLargestDraftThatCanBeStored() {
    assertThat(codes(OfferRules.onSaving(sized(20, 0), Set.of(TAX)))).isEmpty();
    assertThat(codes(OfferRules.onSaving(sized(21, 0), Set.of(TAX))))
        .contains("requires.invalid", "usage.too-many", "allowance.too-many");
    assertThat(codes(OfferRules.onSaving(sized(20, 1), Set.of(TAX))))
        .contains("name.too-long", "description.too-long", "usage.step", "usage.minimum")
        .contains("allowance.amount");
  }

  @Test
  void aPriceStaysBelowABillion() {
    assertThat(codes(new Draft().with(draft -> draft.monthly = price("999999999.99")).faults()))
        .isEmpty();
    assertThat(codes(new Draft().with(draft -> draft.monthly = price("1000000000")).faults()))
        .containsExactly("price.too-large");
    assertThat(codes(new Draft().with(draft -> draft.monthly = price("0.0000001")).faults()))
        .containsExactly("price.scale");
    assertThat(codes(new Draft().with(draft -> draft.monthly = price("20.00000")).faults()))
        .isEmpty();
  }

  @Test
  void anOfferStartsBetweenTheYears2000And9999() {
    assertThat(codes(startingAt("2000-01-01T00:00:00Z"))).isEmpty();
    assertThat(codes(startingAt("9999-12-31T00:00:00Z"))).isEmpty();
    assertThat(codes(startingAt("1999-12-31T23:59:59Z"))).containsExactly("sellable-from.invalid");
    assertThat(codes(startingAt("9999-12-31T00:00:01Z"))).containsExactly("sellable-from.invalid");
  }

  @Test
  void aLaterVersionStartsAfterTheNewestOne() {
    assertThat(codes(new Draft().with(draft -> draft.newestStart = NOW.minusSeconds(1)).faults()))
        .isEmpty();
    assertThat(
            codes(
                new Draft()
                    .with(
                        draft -> {
                          draft.from = null;
                          draft.newestStart = NOW;
                        })
                    .faults()))
        .containsExactly("sellable-from.overlaps");
  }

  @Test
  void aCodeHasCapitalsDigitsAndSingleHyphens() {
    assertThat(List.of("LK-POST-20", "A", "7", "A".repeat(30))).allMatch(OfferRules::isCode);
    assertThat(List.of("", "lk-post-20", "LK POST 20", "LK--20", "-LK", "LK-", "A".repeat(31), "Ä"))
        .noneMatch(OfferRules::isCode);
  }

  private static OfferTerms sized(int rows, int beyond) {
    long units = 1_000_000_000_000_000L + beyond;
    return new OfferTerms(
        "n".repeat(80 + beyond),
        "d".repeat(500 + beyond),
        null,
        null,
        List.of(),
        List.of(),
        Collections.nCopies(rows, "LK-POST-35"),
        null,
        null,
        rows > 20
            ? Collections.nCopies(rows, new UsagePrice(30, BigDecimal.ONE, 1, 0, TAX))
            : List.of(new UsagePrice(30, BigDecimal.ONE, units, units, TAX)),
        Collections.nCopies(rows, new Allowance(List.of(10), units, false, true)));
  }

  private static List<Fault> startingAt(String moment) {
    return OfferRules.onSaving(
        OfferTerms.named("Field 20").startingAt(Instant.parse(moment)), Set.of(TAX));
  }

  private static List<String> codes(List<Fault> faults) {
    return faults.stream().map(Fault::code).toList();
  }

  private static Arguments draft(String name, Consumer<Draft> change, String... faults) {
    return arguments(name, change, List.of(faults));
  }

  private static FixedPrice price(String amount) {
    return new FixedPrice(new BigDecimal(amount), TAX);
  }

  private static UsagePrice usage(String amount) {
    return new UsagePrice(30, new BigDecimal(amount), 30, 60, TAX);
  }
}
