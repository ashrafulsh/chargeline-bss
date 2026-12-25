package dev.chargeline.commerce.domain;

public record Talk(int no, State state, NetworkCommand command) {

  public enum State {
    SENT,
    ASKED,
    OPEN,
    CASE,
    DONE,
    OLDER,
    REFUSED
  }

  Talk in(State next) {
    return new Talk(no, next, command);
  }

  Talk sending(NetworkCommand next, State now) {
    return new Talk(no, now, next);
  }

  Talk anew(State now) {
    return new Talk(no + 1, now, command);
  }

  boolean mayBeUnderWay(String id) {
    return command != null && command.commandId().equals(id);
  }
}
