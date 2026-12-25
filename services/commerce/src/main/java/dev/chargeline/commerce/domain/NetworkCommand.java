package dev.chargeline.commerce.domain;

import java.util.UUID;

public record NetworkCommand(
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
}
