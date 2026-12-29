package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RecordPastCreditIT extends NetworkTest {

  private static final Instant START = Instant.parse("2027-01-05T09:00:00Z");

  @BeforeEach
  void january() {
    itIs("2027-01-05T10:00:00Z");
  }

  @Test
  void aRecordPastTheCreditLimitIsBilled() {
    UUID line = lineOf("POSTPAID", "0.00", 1, false, "0");
    used(line, "CREDIT", "199.999");
    used(line, "ALLOWANCE", String.valueOf(MIB));

    arrives(usage(line, "1", 10, MIB, START, START.plusSeconds(60)));

    assertThat(sent("charge.recorded").getLast().get("net").asString()).isEqualTo("0.011000");
    assertThat(outcomes(line)).containsExactly("RATED " + MIB);
    assertThat(unfunded()).isEmpty();
    assertThat(
            owner()
                .queryForObject(
                    "select used::text from bucket where account_id = ? and kind = 'CREDIT'",
                    String.class,
                    accountOf(line)))
        .isEqualTo("200.010000");
    everythingAddsUp();
  }
}
