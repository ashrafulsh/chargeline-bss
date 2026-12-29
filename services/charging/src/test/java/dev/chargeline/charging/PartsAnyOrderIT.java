package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ObjectNode;

class PartsAnyOrderIT extends NetworkTest {

  private static final Instant START = Instant.parse("2027-01-05T09:00:00Z");

  @BeforeEach
  void january() {
    itIs("2027-01-05T10:00:00Z");
  }

  @Test
  void partsShareTheirRoundingInAnyOrder() {
    for (boolean isTurned : List.of(false, true)) {
      UUID line = lineOf("POSTPAID", "0.00", 0, false, "0");
      ObjectNode first =
          usage(line, "9", 10, 102_401, START, START.plusSeconds(60)).put("isFinal", false);
      ObjectNode second =
          usage(line, "9", 10, 102_399, START.plusSeconds(60), START.plusSeconds(120))
              .put("part", 2);

      arrives(isTurned ? second : first);
      arrives(isTurned ? first : second);

      assertThat(money(line)).as("turned " + isTurned).isEqualTo("0.002000");
      assertThat(charged(line)).isEqualTo(204_800);
    }
    everythingAddsUp();
  }

  @Test
  void partsOfOneBatchShareItToo() {
    UUID line = lineOf("POSTPAID", "0.00", 0, false, "0");

    arrives(
        usage(line, "9", 10, 102_399, START.plusSeconds(60), START.plusSeconds(120)).put("part", 2),
        usage(line, "9", 10, 102_401, START, START.plusSeconds(60)).put("isFinal", false));

    assertThat(money(line)).isEqualTo("0.002000");
    everythingAddsUp();
  }

  @Test
  void partsWithoutALiveSideShareItByTheirRecord() {
    UUID line = lineOf("POSTPAID", "0.00", 0, false, "0");
    ObjectNode first = usage(line, "9", 10, 102_401, START, START.plusSeconds(60));
    ObjectNode second =
        usage(line, "9", 10, 102_399, START.plusSeconds(60), START.plusSeconds(120));
    first.put("overlapsLive", false).put("isFinal", false).remove("chargingId");
    second.put("overlapsLive", false).put("part", 2).remove("chargingId");

    arrives(first, second);

    assertThat(money(line)).isEqualTo("0.002000");
    everythingAddsUp();
  }

  @Test
  void aBatchOfOneAccountTakesFewRoundTrips() {
    UUID line = lineOf("POSTPAID", "0.00", 1, false, "0");
    arrives(usage(line, "0", 10, 1, START, START));
    ObjectNode[] batch =
        IntStream.rangeClosed(1, 50)
            .mapToObj(number -> usage(line, "" + number, 10, MIB, START, START.plusSeconds(number)))
            .toArray(ObjectNode[]::new);

    int seen = trips.during(() -> arrives(batch));

    assertThat(seen).as(String.join("\n", trips.seen())).isLessThanOrEqualTo(20);
    assertThat(outcomes(line)).hasSize(51);
    everythingAddsUp();
  }
}
