package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ReverseRestoresIT extends CorrectionScenes {

  @Test
  void allowanceAndWalletAreAsBefore() {
    UUID line = lineOf("PREPAID", "0.00", 1, false, "5.00");

    restores(line, 10, 3 * MIB, "ALLOWANCE", "WALLET");
  }

  @Test
  void theCapAndTheCreditLimitAreAsBefore() {
    UUID line = lineOf("POSTPAID", "0.00", 1, false, "0");

    restores(line, 20, 3 * MIB, "CAP", "CREDIT");
  }

  @Test
  void aBucketThatEndedLongAgoGetsNothingBack() {
    UUID line = lineOf("POSTPAID", "0.00", 5, false, "0");
    used(line, "1", 10, MIB, 0);
    itIs("2027-05-03T10:00:00Z");

    assertThat(reversed(chargeOf(line, 0)).status()).isEqualTo(201);

    assertThat(balances(line)).containsExactly("ALLOWANCE 5242880.000000 1048576.000000 0.000000");
    everythingAddsUp();
  }

  @Test
  void aBucketThatEndedLastMonthGetsItsUnitsBack() {
    UUID line = lineOf("POSTPAID", "0.00", 5, false, "0");
    used(line, "1", 10, MIB, 0);
    itIs("2027-02-20T10:00:00Z");

    assertThat(reversed(chargeOf(line, 0)).status()).isEqualTo(201);

    assertThat(balances(line)).isEmpty();
    everythingAddsUp();
  }

  private void restores(UUID line, int group, long units, String... kinds) {
    used(line, "0", group, STEP, 0);
    List<String> before = balances(line);
    used(line, "1", group, units, 5);
    assertThat(balances(line)).isNotEqualTo(before);
    assertThat(balances(line).stream().map(row -> row.split(" ")[0])).contains(kinds);

    Answer back = reversed(chargeOf(line, 1));

    assertThat(back.status()).as(String.valueOf(back.body())).isEqualTo(201);
    assertThat(balances(line).stream().filter(row -> !row.contains(" 0.000000 0.000000")).toList())
        .isEqualTo(before.stream().filter(row -> !row.contains(" 0.000000 0.000000")).toList());
    everythingAddsUp();
  }
}
