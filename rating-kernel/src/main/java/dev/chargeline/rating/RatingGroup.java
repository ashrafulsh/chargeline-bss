package dev.chargeline.rating;

import java.util.Arrays;

public enum RatingGroup {
  HOME_DATA(10, UsageUnit.BYTES),
  ROAMING_DATA(20, UsageUnit.BYTES),
  VOICE(30, UsageUnit.SECONDS),
  SMS(40, UsageUnit.ITEMS),
  FIXED_DATA(50, UsageUnit.BYTES),
  ZERO_RATED(90, UsageUnit.BYTES);

  private final int code;
  private final UsageUnit unit;

  RatingGroup(int code, UsageUnit unit) {
    this.code = code;
    this.unit = unit;
  }

  public int code() {
    return code;
  }

  public UsageUnit unit() {
    return unit;
  }

  public static RatingGroup ofCode(int code) {
    return Arrays.stream(values())
        .filter(group -> group.code == code)
        .findFirst()
        .orElseThrow(() -> new IllegalArgumentException("unknown rating group " + code));
  }
}
