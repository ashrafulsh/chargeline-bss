package dev.chargeline.commerce.domain;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record LineItem(UUID id, Role role, Offer offer, Instant from, Instant to) {

  public enum Role {
    MAIN,
    ADDON
  }

  public record Offer(
      UUID versionId, String code, OfferKind kind, String name, List<String> requiresCodes) {

    public static Offer of(OfferVersion version) {
      return new Offer(
          version.id(),
          version.code(),
          version.kind(),
          version.terms().name(),
          version.terms().requiresCodes());
    }
  }

  boolean runsAt(Instant moment) {
    return !from.isAfter(moment) && !isOverAt(moment);
  }

  boolean isOverAt(Instant moment) {
    return to != null && !to.isAfter(moment);
  }

  LineItem startingAt(Instant start) {
    return new LineItem(id, role, offer, start, to);
  }

  LineItem endingAt(Instant end) {
    return isOverAt(end) ? this : new LineItem(id, role, offer, from, end);
  }
}
