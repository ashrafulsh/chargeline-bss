package dev.chargeline.commerce.domain;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.platform.core.ProrationRule.Period;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class CycleDayTest {

  private static final LocalDate TENTH = LocalDate.of(2027, 1, 10);
  private static final LocalDate FEBRUARY = LocalDate.of(2027, 2, 1);

  @Test
  void aChangeMakesOneShortPeriodAfterTheRunningOne() {
    CycleDay changed = CycleDay.of(1).changedTo(15, TENTH);

    assertThat(changed).isEqualTo(new CycleDay(1, 15, FEBRUARY));
    assertThat(changed.periodEnd(TENTH)).isEqualTo(FEBRUARY);
    assertThat(changed.periodEnd(LocalDate.of(2027, 1, 31))).isEqualTo(FEBRUARY);

    LocalDate end = changed.periodEnd(FEBRUARY);
    assertThat(end).isEqualTo(LocalDate.of(2027, 2, 15));
    assertThat(ChronoUnit.DAYS.between(FEBRUARY, end)).isEqualTo(14);
    assertThat(changed.periodEnd(end)).isEqualTo(LocalDate.of(2027, 3, 15));
  }

  @Test
  void aPeriodRunsFromOneCycleDayToTheNext() {
    assertThat(CycleDay.of(1).period(TENTH))
        .isEqualTo(new Period(LocalDate.of(2027, 1, 1), FEBRUARY));
    assertThat(CycleDay.of(1).period(FEBRUARY))
        .isEqualTo(new Period(FEBRUARY, LocalDate.of(2027, 3, 1)));
    assertThat(CycleDay.of(31).period(LocalDate.of(2027, 2, 10)))
        .isEqualTo(new Period(LocalDate.of(2027, 1, 31), LocalDate.of(2027, 2, 28)));
    assertThat(CycleDay.of(1).changedTo(15, TENTH).period(LocalDate.of(2027, 1, 31)))
        .isEqualTo(new Period(LocalDate.of(2027, 1, 1), FEBRUARY));
    assertThat(CycleDay.of(1).changedTo(15, TENTH).period(LocalDate.of(2027, 2, 5)))
        .isEqualTo(new Period(FEBRUARY, LocalDate.of(2027, 2, 15)));
    assertThat(CycleDay.of(1).changedTo(15, TENTH).period(LocalDate.of(2027, 3, 20)))
        .isEqualTo(new Period(LocalDate.of(2027, 3, 15), LocalDate.of(2027, 4, 15)));
  }

  @Test
  void aSecondChangeBeforeTheFirstCountsDoesNotMoveItsStart() {
    CycleDay changed = CycleDay.of(1).changedTo(15, TENTH).changedTo(20, TENTH.plusDays(5));

    assertThat(changed).isEqualTo(new CycleDay(1, 20, FEBRUARY));
  }

  @Test
  void aChangeBackLeavesNothingWaiting() {
    assertThat(CycleDay.of(1).changedTo(15, TENTH).changedTo(1, TENTH)).isEqualTo(CycleDay.of(1));
    assertThat(CycleDay.of(1).changedTo(1, TENTH)).isEqualTo(CycleDay.of(1));
  }

  @Test
  void theNewDayIsTheOnlyOneFromItsStartOn() {
    CycleDay changed = CycleDay.of(1).changedTo(15, TENTH);

    assertThat(changed.on(FEBRUARY.minusDays(1))).isEqualTo(changed);
    assertThat(changed.on(FEBRUARY)).isEqualTo(CycleDay.of(15));
    assertThat(changed.changedTo(1, FEBRUARY))
        .isEqualTo(new CycleDay(15, 1, LocalDate.of(2027, 2, 15)));
  }

  @Test
  void theThirtyFirstIsTheLastDayOfAShorterMonthAndDoesNotDrift() {
    List<LocalDate> ends =
        Stream.iterate(LocalDate.of(2027, 1, 31), CycleDay.of(31)::periodEnd).limit(5).toList();

    assertThat(ends)
        .containsExactly(
            LocalDate.of(2027, 1, 31),
            LocalDate.of(2027, 2, 28),
            LocalDate.of(2027, 3, 31),
            LocalDate.of(2027, 4, 30),
            LocalDate.of(2027, 5, 31));
    assertThat(CycleDay.of(30).periodEnd(LocalDate.of(2028, 1, 30)))
        .isEqualTo(LocalDate.of(2028, 2, 29));
  }
}
