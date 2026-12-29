package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ObjectNode;

class FileFillsGapIT extends NetworkTest {

  private static final Instant START = Instant.parse("2027-01-05T09:00:00Z");

  @BeforeEach
  void january() {
    itIs("2027-01-05T10:00:00Z");
  }

  @Test
  void theFileAddsOnlyWhatTheLiveReportsMissed() {
    UUID line = lineOf("POSTPAID", "0.00", 1, false, "0");

    arrives(part(line, 1, START, START.plusSeconds(600)));
    assertThat(charged(line)).isEqualTo(10 * MIB);

    send(
        BASE + "/" + UUID.randomUUID() + "/update",
        sentAt(using(report(2), 10, 1, 10 * MIB), START.plusSeconds(1200))
            .put("subscriberIdentifier", subscriber(line)));
    assertThat(charged(line)).isEqualTo(10 * MIB);

    arrives(part(line, 2, START.plusSeconds(600), START.plusSeconds(1200)));
    assertThat(charged(line)).isEqualTo(20 * MIB);
    assertThat(outcomes(line)).containsExactly("RATED " + 10 * MIB, "RATED " + 10 * MIB);
    everythingAddsUp();
  }

  private static ObjectNode part(UUID line, int number, Instant start, Instant end) {
    return usage(line, "4711", 10, 10 * MIB, start, end)
        .put("part", number)
        .put("isFinal", number == 2);
  }
}
