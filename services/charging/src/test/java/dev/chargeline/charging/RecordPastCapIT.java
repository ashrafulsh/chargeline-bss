package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ObjectNode;

class RecordPastCapIT extends CapScenes {

  private static final Instant START = Instant.parse("2027-01-04T10:00:00Z");

  @Test
  void aFullCapThatIsNotLiftedPaysNothing() {
    UUID line = lineOf("POSTPAID", "0.00", 1, false, "0");
    used(line, "CAP", "50");

    arrives(roamed(line, "1", MIB));

    assertThat(money(line)).isEqualTo("0.000000");
    assertThat(unfunded()).containsExactly("CAP " + MIB);
    assertThat(sent("usage.unfunded").getFirst().get("listValue").asString()).isEqualTo("0.022000");
    assertThat(limit(line, "CAP")).isEqualTo("50.000000 50.000000 0.000000");
    assertThat(outcomes(line)).containsExactly("UNFUNDED " + MIB);
    everythingAddsUp();
  }

  @Test
  void aLiftedCapLetsTheRecordThrough() {
    UUID line = lineOf("POSTPAID", "0.00", 1, false, "0");
    used(line, "CAP", "50");
    assertThat(lift(person("nora", "agent"), line).status()).isLessThan(300);

    arrives(roamed(line, "1", MIB));

    assertThat(money(line)).isEqualTo("0.022000");
    assertThat(unfunded()).isEmpty();
    assertThat(limit(line, "CAP")).isEqualTo("50.000000 50.022000 0.000000");
    assertThat(outcomes(line)).containsExactly("RATED " + MIB);
    everythingAddsUp();
  }

  @Test
  void whatIsLeftOfTheCapPaysAPart() {
    UUID line = lineOf("POSTPAID", "0.00", 1, false, "0");
    used(line, "CAP", "49.997");

    arrives(roamed(line, "1", 2 * CENT / 5));

    assertThat(money(line)).isEqualTo("0.002000");
    assertThat(charged(line)).isEqualTo(CENT / 5);
    assertThat(unfunded()).containsExactly("CAP " + CENT / 5);
    assertThat(outcomes(line)).containsExactly("PARTLY_FUNDED " + 2 * CENT / 5);
    everythingAddsUp();
  }

  private static ObjectNode roamed(UUID line, String id, long bytes) {
    return usage(line, id, 20, bytes, START, START.plusSeconds(60));
  }
}
