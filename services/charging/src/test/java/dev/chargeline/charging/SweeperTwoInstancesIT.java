package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SweeperTwoInstancesIT extends NetworkTest {

  private static final Instant START = Instant.parse("2027-01-05T10:00:00Z");
  private static final int SESSIONS = 1_000;
  private static final int LINES = 20;

  @Test
  void everySessionIsReleasedOnce() {
    itIs(START.toString());
    for (int number = 0; number < LINES; number++) {
      UUID line = lineWith("0.00", 1024, false, "0");
      for (int session = 0; session < SESSIONS / LINES; session++) {
        open(line, 5000 + session);
      }
    }
    itIs(START.plusSeconds(3_911).toString());

    atTheSameTime(List.of(this::sweep, this::sweep));
    sweep();

    assertThat(count("charging_session", "state = 'EXPIRED'")).isEqualTo(SESSIONS);
    assertThat(count("reservation", "state = 'RELEASED'")).isEqualTo(SESSIONS);
    assertThat(count("balance_entry", "kind = 'EXPIRY'")).isEqualTo(SESSIONS);
    assertThat(count("outbox_event", "type = 'session.expired'")).isEqualTo(SESSIONS);
    assertThat(count("bucket", "reserved <> 0")).isZero();
    assertThat(count("charging_account", "open_sessions <> 0")).isZero();
    everythingAddsUp();
  }

  private int count(String table, String rows) {
    return owner()
        .queryForObject(
            "select count(*) from " + table + " where tenant_id = ? and " + rows,
            Integer.class,
            operator);
  }
}
