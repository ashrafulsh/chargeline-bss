package dev.chargeline.commerce.application;

import dev.chargeline.commerce.domain.BillingAccount;
import dev.chargeline.commerce.domain.Subscription;
import dev.chargeline.commerce.domain.SubscriptionState;
import dev.chargeline.commerce.domain.SuspensionReason;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record LineView(
    LineRow row, BillingAccount account, List<Order> openOrders, List<Step> history) {

  public record Order(UUID id, String number, boolean waiting) {}

  public record Step(
      long version,
      SubscriptionState from,
      SubscriptionState to,
      String action,
      SuspensionReason reason,
      String actor,
      Instant at) {}

  public Subscription line() {
    return row.line();
  }
}
