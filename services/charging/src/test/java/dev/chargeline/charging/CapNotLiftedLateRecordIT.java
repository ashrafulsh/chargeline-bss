package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.charging.application.SessionWatch;
import dev.chargeline.charging.domain.SessionOutcome.Work;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

class CapNotLiftedLateRecordIT extends CapScenes {

  private static final Instant EARLIER = Instant.parse("2027-01-04T10:00:00Z");

  @Autowired MeterRegistry metrics;
  @Autowired SessionWatch watch;

  @Test
  void aLateFileIsNotChargedPastTheCap() {
    UUID line = lineOf("POSTPAID", "0.00", 1, false, "0");
    recorded(line, 1L, 20, 5_000 * CENT, EARLIER, EARLIER.plusSeconds(60), true);
    double before = units();

    Work work =
        recorded(line, 2L, 20, MIB, EARLIER.plusSeconds(90), EARLIER.plusSeconds(120), true);

    assertThat(work.charges()).isEmpty();
    assertThat(unfunded()).containsExactly("CAP " + MIB);
    JsonNode event = sent("usage.unfunded").getFirst();
    assertThat(sent("usage.unfunded")).hasSize(1);
    assertThat(event.get("reason").asString()).isEqualTo("CAP");
    assertThat(new BigDecimal(event.get("units").asString())).isEqualByComparingTo("1048576");
    assertThat(event.get("listValue").asString()).isEqualTo("0.022000");
    assertThat(event.get("subscriptionId").asString()).isEqualTo(line.toString());
    assertThat(limit(line, "CAP")).isEqualTo("50.000000 50.000000 0.000000");
    assertThat(units() - before).isEqualTo(MIB);
    everythingAddsUp();
  }

  @Test
  void usageOfAnEarlierMonthMeetsACapOfThatMonth() {
    UUID line = lineOf("POSTPAID", "0.00", 1, false, "0");
    withoutCaps(line);
    itIs("2027-02-02T10:00:00Z");

    recorded(line, 1L, 20, 12_000 * CENT, EARLIER, EARLIER.plusSeconds(60), true);
    recorded(line, 2L, 20, CENT, EARLIER.plusSeconds(90), EARLIER.plusSeconds(120), true);

    assertThat(limit(line, "CAP")).isEqualTo("50.000000 50.000000 0.000000");
    assertThat(unfunded()).containsExactlyInAnyOrder("CAP " + 7_000 * CENT, "CAP " + CENT);
    assertThat(cap(line).get("used").asString()).isEqualTo("0.000000");
    everythingAddsUp();
  }

  @Test
  void anEndedLineIsCappedInTheNextMonthToo() {
    UUID line = lineOf("POSTPAID", "0.00", 1, false, "0");
    owner()
        .update(
            "update charged_subscription set state = 'TERMINATED',"
                + " items = jsonb_set(items, '{0,to}', '\"2027-01-20T00:00:00Z\"') where id = ?",
            line);
    itIs("2027-02-05T10:00:00Z");
    Instant later = Instant.parse("2027-02-04T10:00:00Z");

    recorded(line, 1L, 20, 6_000 * CENT, later, later.plusSeconds(60), true);

    assertThat(unfunded()).containsExactly("CAP " + 1_000 * CENT);
    assertThat(sent("cap.threshold-crossed")).hasSize(1);
    everythingAddsUp();
  }

  @Test
  void theWatchAddsUpWhatOneDayWasWorth() {
    UUID account = accountOf(lineOf("POSTPAID", "0.00", 1, false, "0"));
    long now = Instant.parse("2027-01-05T10:00:00Z").toEpochMilli();
    notPaid(account, now, "400000");
    notPaid(account, now - Duration.ofHours(23).toMillis(), "500000");
    notPaid(account, now - Duration.ofHours(25).toMillis(), "9000000");

    watch.work();

    assertThat(metrics.get("cl.unfunded.value.day").gauge().value()).isEqualTo(900_000);
  }

  private static void notPaid(UUID account, long madeAt, String value) {
    owner()
        .update(
            "insert into unfunded_usage (id, tenant_id, reason, account_id, rating_group, units,"
                + " value_at_list, source_ref)"
                + " select ?, tenant_id, 'CAP', id, 20, 1, ?::numeric, ?"
                + " from charging_account where id = ?",
            new UUID(madeAt << 16, 1),
            value,
            "watch:" + madeAt,
            account);
  }

  private double units() {
    return metrics.counter("cl.unfunded.units", "reason", "CAP").count();
  }
}
