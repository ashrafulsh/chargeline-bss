package dev.chargeline.commerce.domain;

public enum TaskKind {
  RESERVE_RESOURCES,
  CREATE_SUBSCRIPTION,
  NETWORK_ACTIVATE,
  CONFIRM_ACTIVE,
  NETWORK_MODIFY,
  APPLY_CHANGE,
  APPLY_STATE,
  NETWORK_SET_STATE,
  NETWORK_DEACTIVATE,
  CONFIRM_TERMINATED,
  RELEASE_RESOURCES,
  NOTIFY;

  public boolean isInTheNetwork() {
    return switch (this) {
      case NETWORK_ACTIVATE, NETWORK_MODIFY, NETWORK_SET_STATE, NETWORK_DEACTIVATE -> true;
      default -> false;
    };
  }
}
