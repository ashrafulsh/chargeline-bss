package dev.chargeline.sandbox.domain;

import java.util.UUID;

public record Command(
    String commandId,
    UUID lineRef,
    long lineSeq,
    Kind kind,
    String supi,
    String msisdn,
    String accessRef,
    String profile,
    Barred barred,
    boolean emergencyAlwaysAllowed) {

  public enum Kind {
    ACTIVATE,
    MODIFY,
    SET_STATE,
    DEACTIVATE
  }

  public enum Barred {
    NONE,
    OUTGOING,
    ALL
  }
}
