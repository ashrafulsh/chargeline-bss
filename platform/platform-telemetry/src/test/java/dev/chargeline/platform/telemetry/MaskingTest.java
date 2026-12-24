package dev.chargeline.platform.telemetry;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class MaskingTest {

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "session of imsi-001010000000001 begins | session of *** begins",
        "supi=001010000000001;slice=1 | supi=***;slice=1",
        "nai-user7@operator.example | ***",
        "to +999 555 0100 now | to *** now",
        "tel:+9995550100 | tel:***",
        "+999-555-0100 | ***",
        "+999 (555) 0100. | ***.",
        "msisdn-9995550100 | ***",
        "%2B9995550100 | ***",
        "called 9995550100 twice | called *** twice",
        "from mira@example.com, again | from ***, again",
        "no account for mira@example.com. | no account for ***.",
        "username=mira%40example.com&max=2 | username=***&max=2",
        "Key (login)=(mira.o'neil+x@mail.example.com) exists | Key (login)=(***) exists",
        "card 4111111111111111 | card ***",
        "card 4111 1111 1111 1111 | card ***",
        "card 4111-1111-1111-1111 | card ***",
        "card 3782 822463 10005 | card ***"
      })
  void whatLooksLikeAPersonIsMasked(String text, String masked) {
    assertThat(Masking.mask(text)).isEqualTo(masked);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "",
        "2026-12-24T10:15:30.123456789Z",
        "2026-12-24T10:15:30+06:00",
        "01912d3e-4111-7111-8111-111111111111",
        "4bf92f3577b34da6a3ce929d0e0e4736",
        "commerce.probe.v1-3@120034 took 12 ms",
        "java.lang.Object@1a2b3c4d",
        "at java.base@25.0.1/java.lang.Thread.run(Thread.java:1447)",
        "GET /api/commerce/v1/users/{id} 200",
        "invoice 100000042 over 1,234,567.89 EUR",
        "1 + 1 = 2"
      })
  void everythingElseStays(String text) {
    assertThat(Masking.mask(text)).isEqualTo(text);
  }

  @Test
  void aLongTextIsNoTrap() {
    String text = "a.b-c%40".repeat(40_000) + "+1 ".repeat(40_000) + "4111 ".repeat(40_000);
    Assertions.assertTimeout(Duration.ofSeconds(2), () -> Masking.mask(text));
  }
}
