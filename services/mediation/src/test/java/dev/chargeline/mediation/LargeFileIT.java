package dev.chargeline.mediation;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("undisturbed")
class LargeFileIT extends MediationTest {

  @Test
  void aHundredThousandRecordsAreReadInAMinute() {
    line(NUMBER);
    UsageFileText text = new UsageFileText(SOURCE, 1);
    for (int no = 0; no < 100_000; no++) {
      text.with("rec-" + no, NUMBER, 1000);
    }
    Instant start = Instant.now();

    var file = loaded(text);

    assertThat(counts(file)).containsExactly(100_000L, 100_000L, 0L, 0L, 0L);
    assertThat(Duration.between(start, Instant.now())).isLessThan(Duration.ofMinutes(1));
    everythingAddsUp();
  }
}
