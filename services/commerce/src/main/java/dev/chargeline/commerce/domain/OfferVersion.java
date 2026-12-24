package dev.chargeline.commerce.domain;

import dev.chargeline.commerce.domain.OfferTerms.FixedPrice;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Currency;
import java.util.List;
import java.util.UUID;

public record OfferVersion(
    UUID id,
    UUID offeringId,
    String code,
    OfferKind kind,
    int number,
    State state,
    long revision,
    String currency,
    OfferTerms terms,
    Instant sellableTo,
    String publishedBy,
    Instant publishedAt,
    Instant retiredAt) {

  public enum State {
    DRAFT,
    PUBLISHED,
    RETIRED
  }

  public enum Sale {
    PLANNED,
    ON_SALE,
    ENDED;

    public static Sale of(State state, Instant from, Instant to, Instant now) {
      if (state != State.PUBLISHED) {
        return null;
      }
      if (now.isBefore(from)) {
        return PLANNED;
      }
      return to == null || now.isBefore(to) ? ON_SALE : ENDED;
    }
  }

  public enum PriceKind {
    RECURRING,
    ONE_TIME,
    USAGE
  }

  public enum Validity {
    CYCLE,
    ADDON_CYCLE
  }

  public record Price(
      PriceKind kind,
      Integer ratingGroup,
      UsageGroup.Unit unit,
      BigDecimal pricePerStep,
      Long stepUnits,
      Long minimumUnits,
      String taxCategory) {}

  public record Grant(
      List<Integer> ratingGroups,
      UsageGroup.Unit unit,
      long amount,
      Validity validity,
      int priority,
      boolean shareable,
      boolean stopWhenEmpty) {}

  private static final int BEFORE_THE_MAIN_OFFER = 10;
  private static final int MAIN_OFFER = 20;

  public int currencyDigits() {
    return digitsOf(currency);
  }

  public static int digitsOf(String currency) {
    return Currency.getInstance(currency).getDefaultFractionDigits();
  }

  public static List<Price> pricesOf(OfferTerms terms) {
    List<Price> prices = new ArrayList<>();
    addFixed(prices, PriceKind.RECURRING, terms.monthlyPrice());
    addFixed(prices, PriceKind.ONE_TIME, terms.oneTimePrice());
    terms
        .usagePrices()
        .forEach(
            usage ->
                prices.add(
                    new Price(
                        PriceKind.USAGE,
                        usage.ratingGroup(),
                        unitOf(usage.ratingGroup()),
                        usage.amount(),
                        usage.stepUnits(),
                        usage.minimumUnits(),
                        usage.taxCategory())));
    return prices;
  }

  public static List<Grant> grantsOf(OfferKind kind, OfferTerms terms) {
    boolean addOn = kind == OfferKind.ADDON;
    return terms.allowances().stream()
        .map(
            allowance ->
                new Grant(
                    allowance.ratingGroups(),
                    unitOf(allowance.ratingGroups().getFirst()),
                    allowance.amount(),
                    addOn ? Validity.ADDON_CYCLE : Validity.CYCLE,
                    addOn ? BEFORE_THE_MAIN_OFFER : MAIN_OFFER,
                    allowance.shareable(),
                    allowance.stopWhenEmpty()))
        .toList();
  }

  private static void addFixed(List<Price> prices, PriceKind kind, FixedPrice price) {
    if (price != null) {
      prices.add(new Price(kind, null, null, price.amount(), null, null, price.taxCategory()));
    }
  }

  private static UsageGroup.Unit unitOf(int ratingGroup) {
    return UsageGroup.ofCode(ratingGroup).orElseThrow().unit();
  }
}
