package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ObjectNode;

class ReplayIT extends NetworkTest {

  private static final Instant START = Instant.parse("2027-01-05T10:00:00Z");

  private UUID line;

  @BeforeEach
  void january() {
    itIs(START.toString());
    line = lineWith("0.00", 100, false, "5.00");
  }

  @RepeatedTest(5)
  void everyCallTwiceAndTenTimesAtOnceHasOneEffect() {
    Reply created = many(BASE, opening());
    assertThat(sessions(line)).containsExactly("OPEN 1");
    assertThat(allowance(line)).startsWith("0 10485760 ");

    many(created.location() + "/update", asking(using(report(2), 10, 1, 3 * MIB), 10));
    assertThat(allowance(line)).startsWith("3145728 10485760 ");
    assertThat(charges(line)).isEqualTo(1);

    many(created.location() + "/release", using(report(3), 10, 2, 2 * MIB));
    assertThat(allowance(line)).startsWith("5242880 0 ");
    assertThat(charges(line)).isEqualTo(2);
    assertThat(sessions(line)).containsExactly("RELEASED 3");

    many(BASE, message(line, 4711L, START, START));
    assertThat(charges(line)).isEqualTo(3);
    assertThat(sent("charge.recorded")).hasSize(3);
    assertThat(anomalies(line)).isEmpty();
    everythingAddsUp();
  }

  @Test
  void theSameNumberWithOtherUseIsRefused() {
    Reply created = open(line);
    update(created, asking(using(report(2), 10, 1, MIB), 10));

    Reply other = update(created, asking(using(report(2), 10, 1, 2 * MIB), 10));

    assertThat(other.status()).isEqualTo(400);
    assertThat(other.cause()).isEqualTo("CHARGING_FAILED");
    assertThat(allowance(line)).startsWith("1048576 10485760 ");
    assertThat(anomalies(line)).contains("CONTENT_CHANGED");
  }

  private ObjectNode opening() {
    return asking(report(1), 10);
  }

  private Reply many(String path, ObjectNode report) {
    report.put("subscriberIdentifier", subscriber(line));
    Reply first = untilTaken(path, report);
    assertThat(first.status()).as(String.valueOf(first.body())).isBetween(200, 204);
    List<Callable<Reply>> calls = new ArrayList<>();
    for (int call = 1; call <= 11; call++) {
      ObjectNode again =
          sentAt(report.deepCopy(), START.plusSeconds(call)).put("retransmissionIndicator", true);
      if (call == 1) {
        calls.add(() -> first);
        assertThat(untilTaken(path, again)).isEqualTo(first);
      } else {
        calls.add(() -> untilTaken(path, again));
      }
    }
    assertThat(atTheSameTime(calls)).containsOnly(first);
    return first;
  }
}
