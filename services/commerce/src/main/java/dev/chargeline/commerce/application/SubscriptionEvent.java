package dev.chargeline.commerce.application;

import dev.chargeline.commerce.domain.BillingAccount;
import dev.chargeline.commerce.domain.LineAction;
import dev.chargeline.commerce.domain.LineItem;
import dev.chargeline.commerce.domain.LineStep;
import dev.chargeline.commerce.domain.Restriction;
import dev.chargeline.commerce.domain.Subscription;
import dev.chargeline.commerce.domain.SubscriptionState;
import dev.chargeline.platform.messaging.Message;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

record SubscriptionEvent(
    UUID subscriptionId,
    UUID accountId,
    UUID customerId,
    long version,
    SubscriptionState state,
    boolean suspended,
    Restriction restriction,
    String supi,
    String msisdn,
    String accessRef,
    List<Item> items,
    Instant effectiveAt,
    LocalDate effectiveLocalDate,
    Instant activatedAt,
    Instant terminateAt,
    Instant terminatedAt) {

  record Item(UUID itemId, LineItem.Role role, UUID offeringVersionId, Instant from, Instant to) {

    static Item of(LineItem item) {
      return new Item(item.id(), item.role(), item.offer().versionId(), item.from(), item.to());
    }
  }

  static JsonNode facts(LineRow row) {
    return facts(row, null, null);
  }

  static Message of(LineStep step, LineRow row, BillingAccount account, Instant now) {
    Instant effective = effectiveAt(step, now);
    return new Message(
        account.id().toString(),
        typeOf(step),
        1,
        facts(row.after(step.after()), effective, account.today(effective)));
  }

  private static JsonNode facts(LineRow row, Instant effectiveAt, LocalDate effectiveLocalDate) {
    Subscription line = row.line();
    return OfferTable.JSON.valueToTree(
        new SubscriptionEvent(
            line.id(),
            line.accountId(),
            line.customerId(),
            line.version(),
            line.state(),
            !line.reasons().isEmpty(),
            line.restriction(),
            row.resources().supi(),
            row.resources().number(),
            row.resources().accessRef(),
            line.items().stream().map(Item::of).toList(),
            effectiveAt,
            effectiveLocalDate,
            line.activatedAt(),
            line.terminateAt(),
            line.terminatedAt()));
  }

  private static String typeOf(LineStep step) {
    SubscriptionState before = step.before().state();
    SubscriptionState after = step.after().state();
    if (step.action() == LineAction.ACTIVATE) {
      return "subscription.activated";
    }
    if (after == SubscriptionState.TERMINATED) {
      return "subscription.terminated";
    }
    if (before == SubscriptionState.ACTIVE && after == SubscriptionState.SUSPENDED) {
      return "subscription.suspended";
    }
    return before == SubscriptionState.SUSPENDED && after == SubscriptionState.ACTIVE
        ? "subscription.resumed"
        : "subscription.changed";
  }

  private static Instant effectiveAt(LineStep step, Instant now) {
    return switch (step.action()) {
      case END -> step.after().terminatedAt();
      case CHANGE_OFFER ->
          step.after().items().stream()
              .filter(
                  item ->
                      step.before().items().stream().noneMatch(old -> old.id().equals(item.id())))
              .findFirst()
              .orElseThrow()
              .from();
      default -> now;
    };
  }
}
