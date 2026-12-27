package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.stream.LongStream;
import org.junit.jupiter.api.RepeatedTest;
import tools.jackson.databind.node.ObjectNode;

class CapTwoSessionsIT extends CapScenes {

  private static final BigDecimal LIMIT = new BigDecimal("50");

  @RepeatedTest(20)
  void sessionsAtTheSameMomentNeverHoldMoreThanTheCap() {
    UUID line = lineOf("POSTPAID", "0.00", 1, false, "0");
    recorded(line, 1L, 20, 4_990 * CENT, start(), end(), true);

    List<Reply> opened =
        atTheSameTime(
            LongStream.range(0, 4)
                .mapToObj(
                    number ->
                        (Callable<Reply>) () -> untilTaken(BASE, asksFor(line, 5_000 + number)))
                .toList());

    long granted =
        opened.stream().filter(one -> one.status() == 201).mapToLong(NetworkTest::granted).sum();
    assertThat(granted).isEqualTo(10 * CENT);
    assertThat(limit(line, "CAP")).isEqualTo("50.000000 49.900000 0.100000");
    everythingAddsUp();
  }

  @RepeatedTest(20)
  void sessionsAtTheSameMomentUseUpTheCapAndNotMore() {
    UUID line = lineOf("POSTPAID", "0.00", 1, false, "0");
    List<Reply> sessions =
        LongStream.range(0, 4).mapToObj(number -> roaming(line, 6_000 + number)).toList();

    atTheSameTime(
        sessions.stream().map(one -> (Callable<Reply>) () -> spends(one, 1_500 * CENT)).toList());

    String[] cap = limit(line, "CAP").split(" ");
    assertThat(new BigDecimal(cap[1])).isEqualByComparingTo(LIMIT);
    assertThat(unfunded()).containsExactly("CAP " + 1_000 * CENT);
    assertThat(told()).containsExactly("WARNING 45.000000", "REACHED 50.000000");
    everythingAddsUp();
  }

  private Reply spends(Reply session, long bytes) {
    return untilTaken(session.location() + "/update", using(report(2), 20, 1, bytes));
  }

  private static ObjectNode asksFor(UUID line, long chargingId) {
    return withId(asking(report(1), 20), chargingId).put("subscriberIdentifier", subscriber(line));
  }

  private static Instant start() {
    return Instant.parse("2027-01-04T10:00:00Z");
  }

  private static Instant end() {
    return start().plusSeconds(600);
  }
}
