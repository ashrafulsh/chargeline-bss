package dev.chargeline.charging.domain;

import dev.chargeline.platform.core.CycleDay;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.stream.IntStream;

public record Cutoff(
    int cycleDay, LocalDate periodStart, LocalDate periodEnd, Instant cutAt, int holdHours) {

  public static List<Cutoff> on(LocalDate date, ZoneId zone, int holdHours) {
    Instant midnight = date.atStartOfDay(zone).toInstant();
    return IntStream.rangeClosed(1, 31)
        .filter(day -> Math.min(day, date.lengthOfMonth()) == date.getDayOfMonth())
        .mapToObj(
            day ->
                new Cutoff(
                    day,
                    CycleDay.of(day).period(date.minusDays(1)).start(),
                    date,
                    midnight,
                    holdHours))
        .toList();
  }
}
