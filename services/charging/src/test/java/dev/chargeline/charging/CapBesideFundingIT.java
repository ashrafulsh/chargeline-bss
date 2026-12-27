package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CapBesideFundingIT extends CapScenes {

  private static final Instant EARLIER = Instant.parse("2027-01-04T10:00:00Z");

  @Test
  void theCapAndTheCreditLimitHoldTheSameGrant() {
    UUID line = lineOf("POSTPAID", "0.00", 1, false, "0");
    recorded(line, 1L, 20, 4_990 * CENT, EARLIER, EARLIER.plusSeconds(60), true);
    recorded(line, 2L, 10, MIB + 10_100 * 102_400L, EARLIER, EARLIER.plusSeconds(60), true);

    Reply created = roaming(line, 3);

    assertThat(granted(created)).isEqualTo(10 * CENT);
    assertThat(group(created).at("/finalUnitIndication/finalUnitAction").asString())
        .isEqualTo("TERMINATE");
    assertThat(limit(line, "CAP")).isEqualTo("50.000000 49.900000 0.100000");
    assertThat(limit(line, "CREDIT")).isEqualTo("200.000000 60.000000 0.100000");
    everythingAddsUp();
  }

  @Test
  void theCapCountsWithoutTaxAndTheWalletPaysWithTax() {
    UUID line = lineOf("PREPAID", "0.00", 1, false, "0.05");

    Reply created = roaming(line, 1);

    assertThat(granted(created)).isEqualTo(2_048_000);
    assertThat(purse(line)).isEqualTo("0.050000 0.000000 0.048000");
    assertThat(limit(line, "CAP")).isEqualTo("50.000000 0.000000 0.040000");
    everythingAddsUp();
  }
}
