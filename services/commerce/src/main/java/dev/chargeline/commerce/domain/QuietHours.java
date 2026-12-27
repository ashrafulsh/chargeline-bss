package dev.chargeline.commerce.domain;

import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

public final class QuietHours {

  private static final LocalTime MORNING = LocalTime.of(8, 0);
  private static final LocalTime EVENING = LocalTime.of(20, 0);

  private QuietHours() {}

  public static Instant after(Instant ready, ZoneId zone) {
    ZonedDateTime there = ready.atZone(zone);
    LocalTime time = there.toLocalTime();
    if (time.isBefore(MORNING)) {
      return there.toLocalDate().atTime(MORNING).atZone(zone).toInstant();
    }
    if (time.isBefore(EVENING)) {
      return ready;
    }
    return there.toLocalDate().plusDays(1).atTime(MORNING).atZone(zone).toInstant();
  }
}
