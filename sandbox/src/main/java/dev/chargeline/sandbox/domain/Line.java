package dev.chargeline.sandbox.domain;

import java.util.Objects;
import java.util.UUID;

public record Line(
    UUID lineRef,
    State state,
    String supi,
    String msisdn,
    String accessRef,
    String profile,
    Command.Barred barred,
    long lineSeq) {

  public enum State {
    ACTIVE,
    INACTIVE
  }

  boolean isActive() {
    return state == State.ACTIVE;
  }

  boolean usesTheSame(Command wanted) {
    return Objects.equals(supi, wanted.supi())
        && Objects.equals(msisdn, wanted.msisdn())
        && Objects.equals(accessRef, wanted.accessRef());
  }

  Line judged(long seq) {
    return new Line(lineRef, state, supi, msisdn, accessRef, profile, barred, seq);
  }
}
