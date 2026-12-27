package dev.chargeline.charging.domain;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record Line(UUID id, List<Item> items) {

  public enum Role {
    MAIN,
    ADDON
  }

  public record Item(UUID itemId, Role role, UUID offeringVersionId, Instant from, Instant to) {

    public Item endingBy(Instant end) {
      return new Item(itemId, role, offeringVersionId, from, endWithin(end));
    }

    boolean runsWithin(Instant start, Instant end) {
      return from.isBefore(end) && (to == null || to.isAfter(start) && to.isAfter(from));
    }

    public boolean isRunningAt(Instant moment) {
      return !from.isAfter(moment) && !isOverAt(moment);
    }

    boolean isOverAt(Instant moment) {
      return to != null && !to.isAfter(moment);
    }

    Instant endWithin(Instant end) {
      return to != null && to.isBefore(end) ? to : end;
    }
  }
}
