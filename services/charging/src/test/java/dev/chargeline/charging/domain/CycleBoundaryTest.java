package dev.chargeline.charging.domain;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.platform.core.CycleDay;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class CycleBoundaryTest {

  private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

  @Test
  void theLastDayOfAShorterMonthBeginsThePeriod() {
    Cycle cycle = new Cycle(CycleDay.of(31), BERLIN);
    List<LocalDate> starts =
        Stream.iterate(
                cycle.at(Instant.parse("2027-02-10T12:00:00Z")), running -> cycle.at(running.end()))
            .limit(4)
            .map(running -> running.days().start())
            .toList();
    assertThat(starts)
        .extracting(LocalDate::toString)
        .containsExactly("2027-01-31", "2027-02-28", "2027-03-31", "2027-04-30");
  }

  @ParameterizedTest
  @CsvSource({
    "2027-04-01, 2027-03-31T22:00:00Z",
    "2027-03-01, 2027-02-28T23:00:00Z",
  })
  void aPeriodBeginsAtLocalMidnight(LocalDate first, Instant start) {
    Cycle cycle = new Cycle(CycleDay.of(1), BERLIN);
    assertThat(cycle.at(start).start()).isEqualTo(start);
    assertThat(cycle.at(start).days().start()).isEqualTo(first);
    assertThat(cycle.at(start.minusMillis(1)).end()).isEqualTo(start);
  }
}
