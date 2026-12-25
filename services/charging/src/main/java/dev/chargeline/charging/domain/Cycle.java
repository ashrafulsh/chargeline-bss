package dev.chargeline.charging.domain;

import dev.chargeline.platform.core.CycleDay;
import dev.chargeline.platform.core.ProrationRule.Period;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

public record Cycle(CycleDay day, LocalDate from, ZoneId zone) {

  public record Running(Period days, Instant start, Instant end) {}

  public Cycle(CycleDay day, ZoneId zone) {
    this(day, null, zone);
  }

  public Running at(Instant moment) {
    Period whole = day.period(dayOf(moment));
    Period days = whole;
    if (from != null && from.isAfter(whole.start()) && from.isBefore(whole.end())) {
      days =
          dayOf(moment).isBefore(from)
              ? new Period(whole.start(), from)
              : new Period(from, whole.end());
    }
    return new Running(days, startOf(days.start()), startOf(days.end()));
  }

  public LocalDate dayOf(Instant moment) {
    return LocalDate.ofInstant(moment, zone);
  }

  private Instant startOf(LocalDate date) {
    return date.atStartOfDay(zone).toInstant();
  }
}
