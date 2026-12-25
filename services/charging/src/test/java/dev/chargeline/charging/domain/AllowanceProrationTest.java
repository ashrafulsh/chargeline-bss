package dev.chargeline.charging.domain;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.platform.core.ProrationRule.Period;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class AllowanceProrationTest {

  private static final long MEBIBYTE = 1024 * 1024;
  private static final Period JANUARY =
      new Period(LocalDate.parse("2027-01-01"), LocalDate.parse("2027-02-01"));
  private static final LocalDate THE_SIXTEENTH = LocalDate.parse("2027-01-16");

  @ParameterizedTest
  @CsvSource({"5120,2643", "40960,21141"})
  void dataRoundsUpToWholeMebibytes(long granted, long left) {
    assertThat(AllowanceUnit.BYTE.part(granted * MEBIBYTE, JANUARY, THE_SIXTEENTH))
        .isEqualTo(left * MEBIBYTE);
  }

  @Test
  void callsRoundUpToWholeMinutesAndMessagesToWholeOnes() {
    assertThat(AllowanceUnit.SECOND.part(1_000 * 60, JANUARY, THE_SIXTEENTH)).isEqualTo(517 * 60);
    assertThat(AllowanceUnit.MESSAGE.part(500, JANUARY, THE_SIXTEENTH)).isEqualTo(259);
  }

  @ParameterizedTest
  @CsvSource({"BYTE,1000", "BYTE,5368709121", "SECOND,90", "MESSAGE,7"})
  void aWholePeriodGivesExactlyTheAllowance(AllowanceUnit unit, long granted) {
    assertThat(unit.part(granted, JANUARY, JANUARY.start())).isEqualTo(granted);
  }

  @Test
  void theLastDayStillGivesSomethingAndTheEndNothing() {
    assertThat(AllowanceUnit.MESSAGE.part(1, JANUARY, LocalDate.parse("2027-01-31"))).isEqualTo(1);
    assertThat(AllowanceUnit.MESSAGE.part(500, JANUARY, JANUARY.end())).isZero();
  }

  @Test
  void theLargestAllowanceIsExact() {
    long most = 1L << 53;
    assertThat(AllowanceUnit.BYTE.part(most, JANUARY, THE_SIXTEENTH))
        .isEqualTo(4_648_877_035_618_304L);
  }
}
