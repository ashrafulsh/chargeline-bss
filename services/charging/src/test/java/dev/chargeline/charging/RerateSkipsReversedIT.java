package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ObjectNode;

class RerateSkipsReversedIT extends CorrectionScenes {

  @Test
  void aChargeThatAPersonTookBackStaysTakenBack() {
    UUID line = lineOf("POSTPAID", "0.00", 0, false, "0");
    arrives(part(line, 1), part(line, 2), part(line, 3));
    UUID second = chargeOf(line, 1);
    assertThat(reversed(second).status()).isEqualTo(201);

    Answer done = rerated(line, pricedAt("0.002"));

    assertThat(done.body().get("charges").asInt()).isEqualTo(2);
    assertThat(done.text("oldSum")).isEqualTo("0.020000");
    assertThat(done.text("newSum")).isEqualTo("0.040000");
    assertThat(money(line)).isEqualTo("0.040000");
    assertThat(charged(line)).isEqualTo(20 * STEP);
    assertThat(
            owner()
                .queryForObject(
                    "select count(*) from charge where reverses = ?", Integer.class, second))
        .isEqualTo(1);
    everythingAddsUp();
  }

  private static ObjectNode part(UUID line, int number) {
    Instant start = MORNING.plusSeconds(60L * number);
    return usage(line, "p" + number, 10, 10 * STEP, start, start.plusSeconds(60))
        .put("chargingId", "900")
        .put("part", number)
        .put("isFinal", false);
  }
}
