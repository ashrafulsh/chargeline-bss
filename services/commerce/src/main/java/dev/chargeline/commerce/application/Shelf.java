package dev.chargeline.commerce.application;

import dev.chargeline.commerce.domain.OfferVersion;
import java.time.Instant;
import java.util.List;

public record Shelf(Instant from, Instant until, String currency, List<OfferVersion> offers) {

  boolean isRightAt(Instant moment) {
    return !moment.isBefore(from) && (until == null || moment.isBefore(until));
  }

  Shelf upTo(int size) {
    return offers.size() <= size ? this : new Shelf(from, until, currency, offers.subList(0, size));
  }
}
