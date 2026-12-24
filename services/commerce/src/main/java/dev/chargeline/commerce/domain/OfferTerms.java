package dev.chargeline.commerce.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public record OfferTerms(
    String name,
    String description,
    String speedProfile,
    Instant sellableFrom,
    List<SalesChannel> channels,
    List<CustomerSegment> segments,
    List<String> requiresCodes,
    FixedPrice monthlyPrice,
    FixedPrice oneTimePrice,
    List<UsagePrice> usagePrices,
    List<Allowance> allowances) {

  public record FixedPrice(BigDecimal amount, String taxCategory) {}

  public record UsagePrice(
      int ratingGroup, BigDecimal amount, long stepUnits, long minimumUnits, String taxCategory) {}

  public record Allowance(
      List<Integer> ratingGroups, long amount, boolean shareable, boolean stopWhenEmpty) {}

  public static OfferTerms named(String name) {
    return new OfferTerms(
        name,
        "",
        null,
        null,
        List.of(SalesChannel.STAFF),
        List.of(CustomerSegment.CONSUMER),
        List.of(),
        null,
        null,
        List.of(),
        List.of());
  }

  public OfferTerms startingAt(Instant start) {
    return new OfferTerms(
        name,
        description,
        speedProfile,
        start,
        channels,
        segments,
        requiresCodes,
        monthlyPrice,
        oneTimePrice,
        usagePrices,
        allowances);
  }
}
