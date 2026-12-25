package dev.chargeline.commerce.domain;

import dev.chargeline.commerce.domain.OrderItem.Start;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public final class CartRules {

  private static final String OFFER = "offeringVersionId";
  private static final String LINE = "subscriptionId";
  private static final String NUMBER = "numberId";
  private static final String SIM = "simId";
  private static final String ACCESS = "accessRef";
  private static final int FIRST_YEAR = 2000;
  private static final int LAST_YEAR = 2099;

  private final List<Fault> faults = new ArrayList<>();
  private final Set<UUID> seen = new HashSet<>();

  private CartRules() {}

  public static List<Fault> check(List<OrderItem> items) {
    CartRules rules = new CartRules();
    for (int place = 0; place < items.size(); place++) {
      rules.item("/items/" + place + "/", items.get(place));
    }
    return List.copyOf(rules.faults);
  }

  private void item(String at, OrderItem item) {
    OrderAction action = item.action();
    refuse(
        item.lineId() == null && action != OrderAction.ADD,
        "line.missing",
        at + LINE,
        "Say which line this is about.");
    refuse(
        item.offerId() != null && action != OrderAction.ADD && action != OrderAction.MODIFY,
        "offer.not-needed",
        at + OFFER,
        "This item takes no offer.");
    boolean newLine = item.addsALine();
    UUID number = item.parts().numberId();
    UUID sim = item.parts().simId();
    refuse(
        number != null && !newLine, "number.not-needed", at + NUMBER, "Only a new line takes one.");
    refuse(sim != null && !newLine, "sim.not-needed", at + SIM, "Only a new line takes one.");
    refuse(
        item.parts().accessRef() != null && !newLine,
        "access.not-needed",
        at + ACCESS,
        "Only a new line takes one.");
    refuse(
        newLine
            && item.parts().accessRef() != null
            && !LineRules.isAccess(item.parts().accessRef()),
        "access.invalid",
        at + ACCESS,
        "Use 1 to 40 letters, digits or hyphens.");
    refuse(
        newLine && number != null && !seen.add(number),
        "number.twice",
        at + NUMBER,
        "Another item has this number already.");
    refuse(
        newLine && sim != null && !seen.add(sim),
        "sim.twice",
        at + SIM,
        "Another item has this SIM card already.");
    refuse(
        item.start() == Start.NEXT_CYCLE && action != OrderAction.MODIFY,
        "when.not-possible",
        at + "when",
        "Only a change of the offer can wait for the next billing period.");
    refuse(
        item.on() != null && action != OrderAction.DELETE,
        "on.not-possible",
        at + "on",
        "Only the end of a line has a last day.");
    refuse(
        item.on() != null
            && action == OrderAction.DELETE
            && (item.on().getYear() < FIRST_YEAR || item.on().getYear() > LAST_YEAR),
        "on.invalid",
        at + "on",
        "Choose a day of this century.");
  }

  private void refuse(boolean wrong, String code, String pointer, String detail) {
    if (wrong) {
      faults.add(new Fault(code, pointer, detail));
    }
  }
}
