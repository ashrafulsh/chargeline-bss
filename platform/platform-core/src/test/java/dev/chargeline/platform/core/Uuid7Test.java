package dev.chargeline.platform.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Instant;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class Uuid7Test {

  private static final Instant MOMENT = Instant.parse("2027-01-16T09:00:00.123Z");

  @Test
  void hasVersionSevenAndTheRfcVariant() {
    UUID id = Uuid7.at(MOMENT);

    assertThat(id.version()).isEqualTo(7);
    assertThat(id.variant()).isEqualTo(2);
  }

  @Test
  void carriesTheMillisecondsOfTheMoment() {
    assertThat(Uuid7.at(MOMENT).getMostSignificantBits() >>> 16).isEqualTo(MOMENT.toEpochMilli());
  }

  @Test
  void sortsByTimeAsText() {
    assertThat(Uuid7.at(MOMENT).toString()).isLessThan(Uuid7.at(MOMENT.plusMillis(1)).toString());
  }

  @Test
  void staysUniqueWithinOneMillisecond() {
    assertThat(
            IntStream.range(0, 10_000).mapToObj(i -> Uuid7.at(MOMENT)).collect(Collectors.toSet()))
        .hasSize(10_000);
  }

  @Test
  void acceptsTheFirstAndTheLastMomentThatFit() {
    long last = (1L << 48) - 1;

    assertThat(Uuid7.at(Instant.EPOCH).getMostSignificantBits() >>> 16).isZero();
    assertThat(Uuid7.at(Instant.ofEpochMilli(last)).getMostSignificantBits() >>> 16)
        .isEqualTo(last);
  }

  @Test
  void rejectsAMomentThatDoesNotFit() {
    assertThatIllegalArgumentException().isThrownBy(() -> Uuid7.at(Instant.ofEpochMilli(-1)));
    assertThatIllegalArgumentException().isThrownBy(() -> Uuid7.at(Instant.ofEpochMilli(1L << 48)));
  }
}
