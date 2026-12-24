package dev.chargeline.commerce.domain;

import dev.chargeline.commerce.domain.LineItem.Offer;
import dev.chargeline.commerce.domain.LineItem.Role;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

final class Lines {

  static final Instant START = Instant.parse("2027-01-10T09:00:00Z");
  static final Instant NOW = Instant.parse("2027-01-16T10:00:00Z");
  static final Instant CUT = Instant.parse("2027-01-31T23:00:00Z");
  static final Offer FIELD_20 = offer("LK-POST-20");
  static final Offer FIELD_35 = offer("LK-POST-35");
  static final Offer EXTRA_LINE = offer("LK-LINE-10", "LK-POST-35");
  static final Offer EXTRA_DATA = offer("LK-ADD-5G", "LK-POST-20", "LK-POST-35");

  private Lines() {}

  static Offer offer(String code, String... requires) {
    return new Offer(
        UUID.nameUUIDFromBytes(code.getBytes()), code, OfferKind.POSTPAID, code, List.of(requires));
  }

  static LineItem main(Offer offer, Instant from, Instant to) {
    return new LineItem(UUID.randomUUID(), Role.MAIN, offer, from, to);
  }

  static Subscription created(Offer offer) {
    return Subscription.created(
        UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), offer, START);
  }

  static Subscription in(SubscriptionState state, SuspensionReason... reasons) {
    return in(state, FIELD_20, reasons);
  }

  static Subscription in(SubscriptionState state, Offer offer, SuspensionReason... reasons) {
    Subscription created = created(offer);
    boolean active =
        state != SubscriptionState.CREATED
            && state != SubscriptionState.PENDING_ACTIVE
            && state != SubscriptionState.CANCELLED;
    return new Subscription(
        created.id(),
        created.accountId(),
        created.customerId(),
        7,
        state,
        Set.of(reasons),
        Restriction.NONE,
        active ? START : null,
        state == SubscriptionState.PENDING_TERMINATE ? CUT : null,
        state == SubscriptionState.TERMINATED ? NOW : null,
        created.items());
  }
}
