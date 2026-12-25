package dev.chargeline.commerce.domain;

import dev.chargeline.commerce.domain.LineItem.Offer;
import dev.chargeline.commerce.domain.LineRules.Buyer;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

public record OrderScene(
    BillingAccount account,
    SalesChannel channel,
    boolean ofAge,
    List<Subscription> lines,
    Map<UUID, OfferVersion> offers,
    Set<UUID> held,
    Set<String> takenAccesses,
    Instant now) {

  public record Planned(OrderItem item, Instant at) {}

  public static List<Subscription> withPlanned(
      List<Subscription> lines,
      List<Planned> planned,
      Map<UUID, OfferVersion> offers,
      Instant now) {
    Map<UUID, Planned> changes =
        planned.stream()
            .collect(
                Collectors.toMap(change -> change.item().lineId(), change -> change, (a, b) -> b));
    return lines.stream()
        .map(
            line ->
                changes.containsKey(line.id())
                    ? changed(line, changes.get(line.id()), offers, now)
                    : line)
        .toList();
  }

  private static Subscription changed(
      Subscription line, Planned change, Map<UUID, OfferVersion> offers, Instant now) {
    OrderItem item = change.item();
    try {
      if (item.action() == OrderAction.MODIFY) {
        return line.changeTo(item.id(), Offer.of(offers.get(item.offerId())), now, change.at())
            .after();
      }
      Subscription ending = line.terminate(change.at()).after();
      return change.at().isAfter(now) ? ending : ending.end(change.at()).after();
    } catch (LineRefused otherwise) {
      return line;
    }
  }

  Optional<Subscription> line(UUID id) {
    return lines.stream().filter(line -> line.id().equals(id)).findFirst();
  }

  OfferVersion offer(OrderItem item) {
    return item.offerId() == null ? null : offers.get(item.offerId());
  }

  Buyer buyer() {
    return new Buyer(account.kind(), account.segment(), channel);
  }

  Instant nextCycle() {
    return account.midnight(account.period(now).end());
  }

  public Instant startOf(OrderItem item) {
    return switch (item.start()) {
      case NOW -> now;
      case NEXT_CYCLE -> nextCycle();
      case ON_DATE -> account.midnight(item.on().plusDays(1));
    };
  }
}
