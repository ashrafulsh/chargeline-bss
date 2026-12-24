package dev.chargeline.commerce.domain;

import static dev.chargeline.commerce.domain.SubscriptionState.ACTIVE;
import static dev.chargeline.commerce.domain.SubscriptionState.CREATED;
import static dev.chargeline.commerce.domain.SubscriptionState.PENDING_ACTIVE;
import static dev.chargeline.commerce.domain.SubscriptionState.PENDING_TERMINATE;
import static dev.chargeline.commerce.domain.SubscriptionState.SUSPENDED;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

public enum LineAction {
  ACCEPT(CREATED),
  ACTIVATE(PENDING_ACTIVE),
  CANCEL(PENDING_ACTIVE),
  SUSPEND(ACTIVE, SUSPENDED, PENDING_TERMINATE),
  RESUME(SUSPENDED, PENDING_TERMINATE),
  CHANGE_OFFER(ACTIVE, SUSPENDED),
  TERMINATE(ACTIVE, SUSPENDED),
  WITHDRAW(PENDING_TERMINATE),
  END(PENDING_TERMINATE);

  private final Set<SubscriptionState> from;

  LineAction(SubscriptionState... from) {
    this.from = Set.of(from);
  }

  public static List<LineAction> allowedIn(SubscriptionState state) {
    return Arrays.stream(values()).filter(action -> action.isAllowedIn(state)).toList();
  }

  boolean isAllowedIn(SubscriptionState state) {
    return from.contains(state);
  }
}
