package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

class SameSessionTwiceIT extends NetworkTest {

  private static final Instant START = Instant.parse("2027-01-05T09:00:00Z");
  private static final Instant NOW = Instant.parse("2027-01-05T10:00:00Z");

  @BeforeEach
  void january() {
    itIs("2027-01-05T10:00:00Z");
  }

  @Test
  void aSessionThatAlsoComesInAFileIsChargedOnce() {
    UUID line = lineOf("POSTPAID", "0.00", 1, false, "0");
    release(open(line), using(report(2), 10, 1, 10 * MIB));
    String live = money(line);

    arrives(usage(line, "4711", 10, 10 * MIB, NOW, NOW));

    assertThat(charges(line)).isEqualTo(1);
    assertThat(charged(line)).isEqualTo(10 * MIB);
    assertThat(money(line)).isEqualTo(live);
    assertThat(outcomes(line)).containsExactly("MATCHED " + 10 * MIB);
    everythingAddsUp();
  }

  @Test
  void withoutTheRowOfTheSessionItWouldBeChargedTwice() {
    UUID line = lineOf("POSTPAID", "0.00", 1, false, "0");
    release(open(line), using(report(2), 10, 1, 10 * MIB));

    arrives(usage(line, "4711", 10, 10 * MIB, NOW, NOW).put("overlapsLive", false));

    assertThat(charges(line)).isEqualTo(2);
    assertThat(charged(line)).isEqualTo(20 * MIB);
    assertThat(outcomes(line)).containsExactly("RATED " + 10 * MIB);
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void aMessageOfASourceWithoutLiveTrafficIsNeverALiveOne(boolean isLiveFirst) {
    UUID line = lineOf("POSTPAID", "0.00", 1, false, "0");
    ObjectNode live = message(line, null, NOW, NOW);
    ObjectNode record =
        usage(line, "9", 40, 1, NOW.plusSeconds(30), NOW.plusSeconds(30))
            .put("overlapsLive", false);
    record.remove("chargingId");

    if (isLiveFirst) {
      send(BASE, live);
    }
    arrives(record);
    if (!isLiveFirst) {
      send(BASE, live);
    }

    assertThat(charges(line)).isEqualTo(2);
    assertThat(money(line)).isEqualTo("0.100000");
    everythingAddsUp();
  }

  @Test
  void aRecordThatComesAgainChangesNothing() {
    UUID line = lineOf("POSTPAID", "0.00", 1, false, "0");
    ObjectNode record = usage(line, "7", 10, 2 * MIB, START, START.plusSeconds(60));

    arrives(record, record);
    arrives(record);

    assertThat(charged(line)).isEqualTo(2 * MIB);
    assertThat(outcomes(line)).containsExactly("RATED " + 2 * MIB);
    everythingAddsUp();
  }

  @Test
  void theChargeNamesBothTotals() {
    UUID line = lineOf("POSTPAID", "0.00", 1, false, "0");
    release(open(line), using(report(2), 10, 1, 2 * MIB));

    arrives(usage(line, "4711", 10, 3 * MIB, NOW, NOW));

    JsonNode charge = sent("charge.recorded").getLast();
    assertThat(charge.get("source").asString()).isEqualTo("RECORD");
    assertThat(charge.get("periodEnd").asString()).isEqualTo("2027-02-01");
    assertThat(
            owner()
                .queryForObject(
                    "select explanation ->> 'onlineUnits' || ' ' || (explanation ->> 'recordUnits')"
                        + " from charge where id = ?",
                    String.class,
                    UUID.fromString(charge.get("chargeId").asString())))
        .isEqualTo(2 * MIB + " " + 3 * MIB);
    assertThat(charged(line)).isEqualTo(3 * MIB);
  }
}
