package dev.chargeline.commerce.domain;

public final class UserRefused extends RuntimeException {

  public enum Reason {
    INVALID,
    UNKNOWN,
    NAME_TAKEN,
    LAST_ADMIN,
    CALLER_LEFT
  }

  private final Reason reason;

  public UserRefused(Reason reason, String message) {
    super(message);
    this.reason = reason;
  }

  public Reason reason() {
    return reason;
  }
}
