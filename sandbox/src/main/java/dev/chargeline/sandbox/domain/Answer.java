package dev.chargeline.sandbox.domain;

import java.time.Instant;

public record Answer(String commandId, String code, Command.Barred barred, Instant at) {

  public static final String DONE = "DONE";
  public static final String OLDER = "NET-409-OLDER";
  public static final String OTHER_CONTENT = "NET-409-COMMAND";
  public static final String NUMBER = "NET-409-NUMBER";
  public static final String SIM = "NET-409-SIM";
  public static final String LINE = "NET-409-LINE";
  public static final String PROFILE = "NET-422-PROFILE";

  public boolean isDone() {
    return code.equals(DONE);
  }
}
