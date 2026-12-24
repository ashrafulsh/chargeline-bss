package dev.chargeline.commerce.application;

import dev.chargeline.commerce.domain.BillingAccount;
import dev.chargeline.commerce.domain.Subscription;
import dev.chargeline.commerce.domain.SubscriptionState;
import dev.chargeline.commerce.domain.SuspensionReason;
import java.time.Instant;
import java.util.List;

public record LineView(LineRow row, BillingAccount account, List<Step> history) {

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
