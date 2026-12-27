package dev.chargeline.commerce.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class MessageValuesTest {

  @ParameterizedTest
  @CsvSource({
    "BYTE,10737418240,10 GiB",
    "BYTE,1610612736,1.5 GiB",
    "BYTE,524288000,500 MiB",
    "BYTE,512,0.5 KiB",
    "BYTE,0,0 KiB",
    "SECOND,18000,300 minutes",
    "MESSAGE,100,100 messages"
  })
  void amountsAreInUnitsThatPeopleKnow(UsageGroup.Unit unit, BigDecimal amount, String shown) {
    assertThat(MessageValues.amount(unit, amount)).isEqualTo(shown);
  }

  @ParameterizedTest
  @CsvSource({
    "40,EUR,40.00 EUR",
    "39.999999,EUR,39.99 EUR",
    "-1.5,EUR,-1.50 EUR",
    "500,JPY,500 JPY"
  })
  void moneyHasTheDigitsOfItsCurrencyAndIsNeverRoundedUp(
      BigDecimal amount, String currency, String shown) {
    assertThat(MessageValues.money(amount, currency)).isEqualTo(shown);
  }

  @Test
  void aDayIsTheDayOfTheAccount() {
    Instant midnightInBerlin = Instant.parse("2027-01-31T23:00:00Z");

    assertThat(MessageValues.day(midnightInBerlin, ZoneId.of("Europe/Berlin")))
        .isEqualTo("1 February 2027");
    assertThat(MessageValues.day(midnightInBerlin, ZoneId.of("UTC"))).isEqualTo("31 January 2027");
  }
}
