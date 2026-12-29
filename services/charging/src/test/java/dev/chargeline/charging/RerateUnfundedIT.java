package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RerateUnfundedIT extends CorrectionScenes {

  @Test
  void whatWasNotChargedIsNeverChargedLater() {
    UUID line = tenOfFifteenSteps();
    UUID same = pricedAt("0.001");
    topUp(accountOf(line), "10.00");
    List<String> before = balances(line);

    for (int time = 0; time < 2; time++) {
      rerated(line, same);

      assertThat(charged(line)).isEqualTo(10 * STEP);
      assertThat(money(line)).isEqualTo("0.010000");
      assertThat(unpaid(line)).containsExactly("FUNDS v1 " + 5 * STEP);
      assertThat(balances(line)).isEqualTo(before);
    }
    everythingAddsUp();
  }

  @Test
  void aPriceThatTheWalletCannotPayLeavesANewRow() {
    UUID line = tenOfFifteenSteps();

    Answer done = rerated(line, pricedAt("0.002"));

    assertThat(charged(line)).isEqualTo(5 * STEP);
    assertThat(money(line)).isEqualTo("0.010000");
    assertThat(unpaid(line)).containsExactly("FUNDS v1 " + 5 * STEP, "FUNDS v2 " + 5 * STEP);
    assertThat(done.text("unfundedUnits")).startsWith(String.valueOf(5 * STEP));
    everythingAddsUp();
  }

  @Test
  void theAllowanceIsUsedOnce() {
    UUID line = lineOf("PREPAID", "0.00", 1, false, "5.00");
    used(line, "1", 10, 3 * MIB, 0);
    List<String> before = balances(line);
    UUID same = pricedAt("0.001");

    rerated(line, same);
    rerated(line, same);

    assertThat(balances(line)).isEqualTo(before);
    assertThat(charged(line)).isEqualTo(3 * MIB);
    assertThat(unpaid(line)).isEmpty();
    everythingAddsUp();
  }

  @Test
  void aCapPaysTheSamePartAgain() {
    UUID line = lineOf("POSTPAID", "0.00", 1, false, "0");
    used(line, "CAP", "49.997");
    used(line, "1", 20, 2 * CENT / 5, 0);
    assertThat(unpaid(line)).containsExactly("CAP v1 " + CENT / 5);
    List<String> before = balances(line);
    UUID same = pricedAt("0.002");

    rerated(line, same);
    assertThat(balances(line)).isEqualTo(before);
    assertThat(lift(person("nora", "agent"), line).status()).isLessThan(300);
    rerated(line, same);

    assertThat(balances(line)).isEqualTo(before);
    assertThat(charged(line)).isEqualTo(CENT / 5);
    assertThat(unpaid(line)).containsExactly("CAP v1 " + CENT / 5);
    everythingAddsUp();
  }

  private UUID tenOfFifteenSteps() {
    UUID line = lineOf("PREPAID", "0.00", 0, false, "5.00");
    used(line, "WALLET", "4.988");
    used(line, "1", 10, 15 * STEP, 0);
    assertThat(charged(line)).isEqualTo(10 * STEP);
    assertThat(unpaid(line)).containsExactly("FUNDS v1 " + 5 * STEP);
    return line;
  }
}
