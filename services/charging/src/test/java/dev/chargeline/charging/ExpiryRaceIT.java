package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.Test;

class ExpiryRaceIT extends NetworkTest {

  private static final int ROUNDS = 500;
  private static final long GRANT = 10 * MIB;
  private static final int ALLOWANCE = 1000;
  private static final long ALL = ALLOWANCE * MIB;
  private static final long STEP = 250_000;
  private static final Instant START = Instant.parse("2027-01-05T10:00:00Z");

  @Test
  void aReportAndTheSweeperNeverBothWin() {
    itIs(START.toString());
    UUID line = lineWith("0.00", ALLOWANCE, false, "0");
    int lived = 0;
    long headStart = 0;
    for (int round = 1; round <= ROUNDS; round++) {
      itIs(START.toString());
      Reply created = open(line, 5000 + round);
      itIs(START.plusSeconds(3_911).toString());
      long waits = headStart;
      AtomicReference<Reply> answer = new AtomicReference<>();
      List<Callable<Boolean>> both =
          List.of(
              () -> {
                LockSupport.parkNanos(waits);
                return sweep();
              },
              () -> {
                answer.set(
                    untilTaken(
                        created.location() + "/update", asking(using(report(2), 10, 1, MIB), 10)));
                return true;
              });

      atTheSameTime(round % 2 == 0 ? both : both.reversed());

      String state = stateOf(created);
      boolean isAlive = state.equals("OPEN");
      lived += isAlive ? 1 : 0;
      headStart = Math.max(0, headStart + (isAlive ? -STEP : STEP));
      assertThat(state).isIn("OPEN", "EXPIRED");
      assertThat(answer.get().status()).isEqualTo(200);
      assertThat(group(answer.get()).has("grantedUnit")).as("round " + round).isEqualTo(isAlive);
      long used = round * MIB;
      long held = isAlive ? GRANT : 0;
      assertThat(allowance(line)).isEqualTo(used + " " + held + " " + (ALL - used - held));
      if (isAlive) {
        assertThat(release(created, report(3)).status()).isEqualTo(204);
      }
    }
    assertThat(lived).as("rounds that the report won").isBetween(1, ROUNDS - 1);
    assertThat(charged(line)).isEqualTo(ROUNDS * MIB);
    everythingAddsUp();
  }

  @Test
  void withoutTheSecondLookALivingSessionLosesItsQuota() {
    itIs(START.toString());
    UUID line = lineWith("0.00", ALLOWANCE, false, "0");
    Reply created = open(line);
    itIs(START.plusSeconds(3_911).toString());
    Reply answer = update(created, asking(using(report(2), 10, 1, MIB), 10));
    assertThat(granted(answer)).isEqualTo(GRANT);

    end(created, "session_end");
    assertThat(stateOf(created)).isEqualTo("OPEN");
    assertThat(active(line)).isEqualTo(1);

    owner().execute(withoutTheSecondLook());
    try {
      end(created, "session_end_blind");
    } finally {
      owner().execute("drop function session_end_blind(uuid, text, text, timestamptz)");
    }
    assertThat(stateOf(created)).isEqualTo("EXPIRED");
    assertThat(active(line)).isZero();
  }

  private static String withoutTheSecondLook() {
    String real =
        owner()
            .queryForObject(
                "select pg_get_functiondef('session_end(uuid,text,text,timestamptz)'::regprocedure)",
                String.class);
    String look = "or (new_state = 'EXPIRED' and known.expires_at > now_is)";
    assertThat(real).contains(look);
    return real.replace(look, "").replace("session_end(", "session_end_blind(");
  }

  private void end(Reply session, String function) {
    owner()
        .queryForList(
            "select "
                + function
                + "(?::uuid, 'EXPIRED', null, ?::timestamptz)::text"
                + " from set_config('app.tenant_id', ?, true)",
            String.class,
            idOf(session),
            START.plusSeconds(3_911).toString(),
            operator.toString());
  }

  private static String stateOf(Reply created) {
    return owner()
        .queryForObject(
            "select state from charging_session where id = ?::uuid", String.class, idOf(created));
  }

  private static String idOf(Reply created) {
    return created.location().substring(created.location().lastIndexOf('/') + 1);
  }
}
