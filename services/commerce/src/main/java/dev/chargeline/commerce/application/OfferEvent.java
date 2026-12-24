package dev.chargeline.commerce.application;

import dev.chargeline.commerce.domain.CustomerSegment;
import dev.chargeline.commerce.domain.OfferKind;
import dev.chargeline.commerce.domain.OfferTerms;
import dev.chargeline.commerce.domain.OfferVersion;
import dev.chargeline.commerce.domain.OfferVersion.Grant;
import dev.chargeline.commerce.domain.OfferVersion.Price;
import dev.chargeline.commerce.domain.OfferVersion.State;
import dev.chargeline.commerce.domain.SalesChannel;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

record OfferEvent(
    UUID versionId,
    UUID offeringId,
    String code,
    OfferKind kind,
    int number,
    long revision,
    State state,
    String name,
    String description,
    String speedProfile,
    Instant sellableFrom,
    List<SalesChannel> channels,
    List<CustomerSegment> segments,
    List<String> requiresCodes,
    String currency,
    List<Price> prices,
    List<Grant> allowances,
    Instant publishedAt,
    Instant retiredAt) {

  static JsonNode of(OfferVersion version) {
    OfferTerms terms = version.terms();
    return OfferTable.JSON.valueToTree(
        new OfferEvent(
            version.id(),
            version.offeringId(),
            version.code(),
            version.kind(),
            version.number(),
            version.revision(),
            version.state(),
            terms.name(),
            terms.description(),
            terms.speedProfile(),
            terms.sellableFrom(),
            terms.channels(),
            terms.segments(),
            terms.requiresCodes(),
            version.currency(),
            OfferVersion.pricesOf(terms),
            OfferVersion.grantsOf(version.kind(), terms),
            version.publishedAt(),
            version.retiredAt()));
  }
}
