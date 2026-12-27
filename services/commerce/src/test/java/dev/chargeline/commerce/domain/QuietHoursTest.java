package dev.chargeline.commerce.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.ZoneId;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class QuietHoursTest {

  @ParameterizedTest
  @CsvSource({
    "Europe/Berlin, 2027-01-15T22:30:00Z, 2027-01-16T07:00:00Z",
    "Europe/Berlin, 2027-01-15T06:59:59Z, 2027-01-15T07:00:00Z",
    "Europe/Berlin, 2027-01-15T07:00:00Z, 2027-01-15T07:00:00Z",
    "Europe/Berlin, 2027-01-15T18:59:59Z, 2027-01-15T18:59:59Z",
    "Europe/Berlin, 2027-01-15T19:00:00Z, 2027-01-16T07:00:00Z",
    "Europe/Berlin, 2027-03-27T22:30:00Z, 2027-03-28T06:00:00Z",
    "Europe/Berlin, 2027-03-28T00:30:00Z, 2027-03-28T06:00:00Z",
    "Europe/Berlin, 2027-10-30T21:30:00Z, 2027-10-31T07:00:00Z",
    "America/New_York, 2027-01-16T01:00:00Z, 2027-01-16T13:00:00Z",
    "Asia/Kolkata, 2027-01-15T14:30:00Z, 2027-01-16T02:30:00Z"
  })
  void aMessageWaitsForTheMorningOfTheCustomer(String zone, Instant ready, Instant sent) {
    assertThat(QuietHours.after(ready, ZoneId.of(zone))).isEqualTo(sent);
  }
}
