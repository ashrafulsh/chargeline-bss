package dev.chargeline.platform.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class EnvelopeTest {

  record Charge(BigDecimal amount) {}

  @Test
  void anAmountKeepsEveryDigit() {
    Envelope envelope =
        Envelope.read(
            """
            {"id":"01a2a3f0-5370-7f68-9e73-69e69a498047","type":"charge.noted","schemaVersion":1,
             "tenantId":"01a2a3f0-5370-7f68-9e73-69e69a498048","occurredAt":"2027-01-16T09:00:00Z",
             "key":"k","data":{"amount":1234567890123.123456}}""");

    assertThat(envelope.as(Charge.class).amount())
        .isEqualTo(new BigDecimal("1234567890123.123456"));
    assertThat(envelope.data()).hasToString("{\"amount\":1234567890123.123456}");
  }
}
