package dev.chargeline.commerce.domain;

import java.time.Instant;

public record NetworkAnswer(String commandId, String code, Instant at) {

  private static final String DONE = "DONE";
  private static final String OLDER = "NET-409-OLDER";

  public boolean isDone() {
    return DONE.equals(code);
  }

  public boolean isOlder() {
    return OLDER.equals(code);
  }
}
