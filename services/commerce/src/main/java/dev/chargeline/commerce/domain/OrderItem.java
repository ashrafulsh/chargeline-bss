package dev.chargeline.commerce.domain;

import dev.chargeline.commerce.domain.LineRules.Parts;
import java.time.LocalDate;
import java.util.Collection;
import java.util.UUID;

public record OrderItem(
    UUID id,
    OrderAction action,
    UUID offerId,
    UUID lineId,
    Parts parts,
    Start start,
    LocalDate on) {

  public enum Start {
    NOW,
    NEXT_CYCLE,
    ON_DATE
  }

  public static final Parts NO_PARTS = new Parts(null, null, null);

  public boolean addsALine() {
    return action == OrderAction.ADD && lineId == null;
  }

  public boolean changesTheOffer() {
    return action == OrderAction.MODIFY || action == OrderAction.DELETE;
  }

  boolean sharesTheLineOf(OrderItem other) {
    return lineId != null && lineId.equals(other.lineId);
  }

  public static boolean endsALine(Collection<OrderItem> items) {
    return items.stream().anyMatch(item -> item.action() == OrderAction.DELETE);
  }
}
