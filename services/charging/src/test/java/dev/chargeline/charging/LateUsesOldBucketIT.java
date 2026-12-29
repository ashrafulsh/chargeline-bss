package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class LateUsesOldBucketIT extends NetworkTest {

  private static final Instant LATE = Instant.parse("2027-01-31T22:50:00Z");

  @BeforeEach
  void february() {
    itIs("2027-01-05T10:00:00Z");
  }

  @Test
  void lateUsageTakesWhatIsLeftOfItsOwnMonth() {
    UUID line = lineOf("POSTPAID", "0.00", 5, false, "0");
    itIs("2027-02-20T10:00:00Z");
    arrives(
        usage(line, "0", 10, 1, LATE.plus(Duration.ofDays(19)), LATE.plus(Duration.ofDays(19))));

    arrives(usage(line, "1", 10, MIB, LATE.minusSeconds(60), LATE));

    assertThat(money(line)).isEqualTo("0.000000");
    assertThat(usedByMonth(line)).containsExactly(MIB, 1L);
    assertThat(sent("charge.recorded").getLast().get("periodStart").asString())
        .isEqualTo("2027-01-01");
    everythingAddsUp();
  }

  private static List<Long> usedByMonth(UUID line) {
    return owner()
        .queryForList(
            "select used::bigint from bucket where account_id = ? and kind = 'ALLOWANCE'"
                + " order by valid_from",
            Long.class,
            accountOf(line));
  }
}
