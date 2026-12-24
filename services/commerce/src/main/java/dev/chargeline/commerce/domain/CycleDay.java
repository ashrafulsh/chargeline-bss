package dev.chargeline.commerce.domain;

import dev.chargeline.platform.core.ProrationRule.Period;
import java.time.LocalDate;
import java.time.YearMonth;

public record CycleDay(int day, Integer next, LocalDate nextFrom) {

  public static CycleDay of(int day) {
    return new CycleDay(day, null, null);
  }

  public CycleDay on(LocalDate today) {
    return next == null || today.isBefore(nextFrom) ? this : of(next);
  }

  public CycleDay changedTo(int wanted, LocalDate today) {
    CycleDay now = on(today);
    return wanted == now.day ? of(wanted) : new CycleDay(now.day, wanted, now.periodEnd(today));
  }

  public LocalDate periodEnd(LocalDate today) {
    CycleDay now = on(today);
    LocalDate thisMonth = now.in(YearMonth.from(today));
    return thisMonth.isAfter(today) ? thisMonth : now.in(YearMonth.from(today).plusMonths(1));
  }

  public Period period(LocalDate today) {
    CycleDay now = on(today);
    LocalDate thisMonth = now.in(YearMonth.from(today));
    LocalDate start =
        thisMonth.isAfter(today) ? now.in(YearMonth.from(today).minusMonths(1)) : thisMonth;
    boolean isTheShortOne = now != this && nextFrom.isAfter(start);
    return new Period(isTheShortOne ? nextFrom : start, periodEnd(today));
  }

  private LocalDate in(YearMonth month) {
    return month.atDay(Math.min(day, month.lengthOfMonth()));
  }
}
