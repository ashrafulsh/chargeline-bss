package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class FileBeforeLiveIT extends NetworkTest {

  @BeforeEach
  void january() {
    itIs("2027-01-05T10:00:00Z");
  }

  @Test
  void aLiveReportAfterItsFileCostsNothingMore() {
    UUID line = lineOf("POSTPAID", "0.00", 1, false, "0");
    Instant start = Instant.parse("2027-01-05T09:50:00Z");
    Instant end = Instant.parse("2027-01-05T10:00:00Z");

    arrives(usage(line, "4711", 10, 10 * MIB, start, end));
    Reply late =
        send(
            BASE + "/" + UUID.randomUUID() + "/release",
            using(report(2), 10, 1, 10 * MIB).put("subscriberIdentifier", subscriber(line)));

    assertThat(late.status()).as(String.valueOf(late.body())).isEqualTo(204);
    assertThat(charges(line)).isEqualTo(1);
    assertThat(charged(line)).isEqualTo(10 * MIB);
    everythingAddsUp();
  }
}
