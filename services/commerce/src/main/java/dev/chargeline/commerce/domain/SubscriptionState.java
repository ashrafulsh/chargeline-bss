package dev.chargeline.commerce.domain;

public enum SubscriptionState {
  CREATED,
  PENDING_ACTIVE,
  ACTIVE,
  SUSPENDED,
  PENDING_TERMINATE,
  TERMINATED,
  CANCELLED;

  public boolean isLive() {
    return this == ACTIVE || this == SUSPENDED || this == PENDING_TERMINATE;
  }

  public boolean isOver() {
    return this == TERMINATED || this == CANCELLED;
  }
}
