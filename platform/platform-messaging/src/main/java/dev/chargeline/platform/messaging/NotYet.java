package dev.chargeline.platform.messaging;

public final class NotYet extends RuntimeException {

  public NotYet(String reason) {
    super(reason, null, false, false);
  }
}
