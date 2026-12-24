package dev.chargeline.platform.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ProrationRuleTest {

  @ParameterizedTest
  @CsvSource({
    "20.00, 2027-01-01, 2027-02-01, 2027-01-16, 2, 10.32",
    "35.00, 2027-01-01, 2027-02-01, 2027-01-16, 2, 18.06",
    "29.99, 2027-02-15, 2027-03-15, 2027-02-20, 2, 24.63",
    "25.00, 2027-01-01, 2027-02-01, 2027-01-10, 2, 17.74",
    "10.00, 2027-01-31, 2027-02-28, 2027-02-10, 2, 6.43",
    "20.00, 2027-01-01, 2027-02-01, 2027-01-01, 2, 20.00",
    "20.00, 2027-01-01, 2027-02-01, 2027-01-31, 2, 0.65",
    "20.00, 2027-01-01, 2027-02-01, 2027-02-01, 2, 0.00",
    "0.15, 2027-02-01, 2027-03-01, 2027-02-15, 2, 0.08",
    "1000, 2027-01-01, 2027-02-01, 2027-01-16, 0, 516",
    "20.000, 2027-01-01, 2027-02-01, 2027-01-16, 3, 10.323"
  })
  void chargesTheDaysThatAreLeft(
      BigDecimal price,
      LocalDate start,
      LocalDate end,
      LocalDate from,
      int digits,
      BigDecimal part) {
    assertThat(new ProrationRule.Period(start, end).rest(price, from, digits)).isEqualTo(part);
  }

  @Test
  void refusesADayOutsideThePeriod() {
    ProrationRule.Period january =
        new ProrationRule.Period(LocalDate.parse("2027-01-01"), LocalDate.parse("2027-02-01"));

    assertThatThrownBy(() -> january.daysLeft(LocalDate.parse("2026-12-31")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> january.daysLeft(LocalDate.parse("2027-02-02")))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void refusesAPeriodWithoutADay() {
    LocalDate day = LocalDate.parse("2027-01-01");

    assertThatThrownBy(() -> new ProrationRule.Period(day, day))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
