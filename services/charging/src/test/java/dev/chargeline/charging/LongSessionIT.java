package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class LongSessionIT extends NetworkTest {

  private static final Instant START = Instant.parse("2027-01-05T10:00:00Z");

  @BeforeEach
  void january() {
    itIs("2027-01-10T10:00:00Z");
  }

  @Test
  void eachDailyRecordOfALongSessionFindsIt() {
    UUID line = lineOf("POSTPAID", "0.00", 1, false, "0");
    Reply session = open(line);
    for (int day = 1; day <= 5; day++) {
      update(session, sentAt(using(report(day + 1), 10, day, MIB), at(day)));
    }
    String live = money(line);

    for (int day = 1; day <= 5; day++) {
      arrives(
          usage(line, "4711", 10, MIB, at(day - 1), at(day))
              .put("part", day)
              .put("isFinal", day == 5));
    }

    assertThat(outcomes(line)).hasSize(5).allMatch(one -> one.equals("MATCHED " + MIB));
    assertThat(charged(line)).isEqualTo(5 * MIB);
    assertThat(money(line)).isEqualTo(live);
    everythingAddsUp();
  }

  private static Instant at(int day) {
    return START.plus(Duration.ofDays(day));
  }
}
