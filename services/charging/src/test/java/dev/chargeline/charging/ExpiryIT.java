package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.charging.application.SessionWatch;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

class ExpiryIT extends NetworkTest {

  private static final Instant START = Instant.parse("2027-01-05T10:00:00Z");
  private static final long GRANT = 10_485_760;
  private static final int ALLOWANCE = 500;

  @Autowired SessionWatch watch;
  @Autowired MeterRegistry metrics;
  private UUID line;

  @BeforeEach
  void aLineWithData() {
    itIs(START.toString());
    line = lineWith("0.00", ALLOWANCE, false, "5.00");
  }

  @Test
  void aSilentSessionGivesItsQuotaBackAfterItsTime() {
    Reply created = open(line);
    assertThat(granted(created)).isEqualTo(GRANT);

    after(3_899);
    sweep();
    assertThat(sessions(line)).containsExactly("OPEN 1");
    assertThat(allowance(line)).isEqualTo("0 " + GRANT + " " + (ALLOWANCE * MIB - GRANT));

    after(3_911);
    sweep();
    sweep();

    assertThat(sessions(line)).containsExactly("EXPIRED 1");
    assertThat(allowance(line)).isEqualTo("0 0 " + ALLOWANCE * MIB);
    assertThat(active(line)).isZero();
    assertThat(openSessions()).isZero();
    assertThat(entries("EXPIRY")).containsExactly("-" + GRANT);
    JsonNode told = sent("session.expired").getFirst();
    assertThat(sent("session.expired")).hasSize(1);
    assertThat(told.get("accountId").asString()).isEqualTo(accountOf(line).toString());
    assertThat(told.get("lastRequestAt").asString()).startsWith("2027-01-05T10:00:00");
    assertThat(told.at("/released/0/units").asString()).isEqualTo(GRANT + ".000000");
    Answer history =
        get(
            person("nadia.agent", "agent"),
            API + "/accounts/" + accountOf(line) + "/balance-entries");
    assertThat(history.status()).isEqualTo(200);
    assertThat(history.body().at("/items/0/kind").asString()).isEqualTo("EXPIRY");
    everythingAddsUp();
  }

  @Test
  void everyReportGivesTheSessionNewTime() {
    Reply created = open(line);
    after(3_800);
    assertThat(update(created, asking(using(report(2), 10, 1, MIB), 10)).status()).isEqualTo(200);

    after(3_800 + 3_899);
    sweep();

    assertThat(sessions(line)).containsExactly("OPEN 2");
  }

  @Test
  void aReportThatComesTooLateIsBookedOnceAndGetsNothing() {
    Reply created = open(line);
    after(3_911);
    sweep();

    Reply late = update(created, asking(using(report(2), 10, 1, 9 * MIB), 10));
    Reply again = update(created, asking(using(report(2), 10, 1, 9 * MIB), 10));

    assertThat(late.status()).isEqualTo(200);
    assertThat(again.body()).isEqualTo(late.body());
    assertThat(group(late).get("resultCode").asString()).isEqualTo("END_USER_SERVICE_DENIED");
    assertThat(sessions(line)).containsExactly("EXPIRED 2");
    assertThat(allowance(line)).isEqualTo(9 * MIB + " 0 " + (ALLOWANCE - 9) * MIB);
    assertThat(charges(line)).isEqualTo(1);
    assertThat(openSessions()).isZero();
    everythingAddsUp();
  }

  @Test
  void aSessionThatHoldsNothingExpiresToo() {
    Reply created = open(line);
    update(created, using(report(2), 10, 1, MIB));
    after(3_911);

    sweep();

    assertThat(sessions(line)).containsExactly("EXPIRED 2");
    assertThat(entries("EXPIRY")).isEmpty();
    assertThat(sent("session.expired").getFirst().get("released")).isEmpty();
  }

  @Test
  void theLongestSilenceIsMeasuredUntilTheQuotaIsBack() {
    open(line);
    after(3_911);
    watch.work();
    assertThat(measured("cl.reserved.units.oldest.seconds")).isGreaterThanOrEqualTo(3_911);
    assertThat(measured("cl.sessions.open")).isGreaterThanOrEqualTo(1);
    assertThat(measured("cl.clock.difference.seconds")).isLessThan(5);
    double open = measured("cl.sessions.open");

    sweep();
    watch.work();

    assertThat(measured("cl.sessions.open")).isEqualTo(open - 1);
  }

  private double measured(String name) {
    return metrics.get(name).gauge().value();
  }

  private static void after(long seconds) {
    itIs(START.plusSeconds(seconds).toString());
  }

  private int openSessions() {
    return owner()
        .queryForObject(
            "select open_sessions from charging_account where id = ?",
            Integer.class,
            accountOf(line));
  }

  private List<String> entries(String kind) {
    return owner()
        .queryForList(
            "select trunc(d_reserved)::text from balance_entry where tenant_id = ? and kind = ?",
            String.class,
            operator,
            kind);
  }
}
