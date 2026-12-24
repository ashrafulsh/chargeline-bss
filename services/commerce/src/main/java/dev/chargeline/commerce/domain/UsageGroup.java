package dev.chargeline.commerce.domain;

import java.util.Arrays;
import java.util.Optional;

public enum UsageGroup {
  HOME_DATA(10, Unit.BYTE),
  ROAMING_DATA(20, Unit.BYTE),
  VOICE(30, Unit.SECOND),
  SMS(40, Unit.MESSAGE),
  FIXED_DATA(50, Unit.BYTE),
  ZERO_RATED(90, Unit.BYTE);

  public enum Unit {
    BYTE,
    SECOND,
    MESSAGE
  }

  private final int code;
  private final Unit unit;

  UsageGroup(int code, Unit unit) {
    this.code = code;
    this.unit = unit;
  }

  public int code() {
    return code;
  }

  public Unit unit() {
    return unit;
  }

  public static Optional<UsageGroup> ofCode(int code) {
    return Arrays.stream(values()).filter(group -> group.code == code).findFirst();
  }
}
