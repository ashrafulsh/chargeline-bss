package dev.chargeline.rating;

import java.util.Arrays;

public enum RatingGroup {
  HOME_DATA(10),
  ROAMING_DATA(20),
  VOICE(30),
  SMS(40),
  FIXED_DATA(50),
  ZERO_RATED(90);

  private final int code;

  RatingGroup(int code) {
    this.code = code;
  }

  public int code() {
    return code;
  }

  public static RatingGroup ofCode(int code) {
    return Arrays.stream(values())
        .filter(group -> group.code == code)
        .findFirst()
        .orElseThrow(() -> new IllegalArgumentException("unknown rating group " + code));
  }
}
