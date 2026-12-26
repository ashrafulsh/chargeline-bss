package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import tools.jackson.databind.node.ObjectNode;

class FirstCallsAtOnceIT extends NetworkTest {

  private static final Instant START = Instant.parse("2027-01-05T10:00:00Z");

  private UUID line;

  @BeforeEach
  void january() {
    itIs(START.toString());
    line = lineWith("0.00", 100, false, "5.00");
  }

  @RepeatedTest(5)
  void tenEqualCreatesAreOneSession() {
    ObjectNode report = asking(report(1), 10).put("subscriberIdentifier", subscriber(line));

    assertThat(tenTimes(BASE, report)).hasSize(1);

    assertThat(sessions(line)).containsExactly("OPEN 1");
    assertThat(allowance(line)).startsWith("0 10485760 ");
  }

  @RepeatedTest(5)
  void tenEqualMessagesAreOneCharge() {
    assertThat(tenTimes(BASE, message(line, 4711L, START, START))).hasSize(1);

    assertThat(charges(line)).isEqualTo(1);
    everythingAddsUp();
  }

  @RepeatedTest(5)
  void tenEqualReportsOfAnUnknownSessionAreOne() {
    ObjectNode report =
        asking(using(report(7), 10, 1, 5 * MIB), 10).put("subscriberIdentifier", subscriber(line));

    assertThat(tenTimes(BASE + "/" + UUID.randomUUID() + "/update", report)).hasSize(1);

    assertThat(allowance(line)).startsWith("5242880 10485760 ");
    assertThat(sessions(line)).containsExactly("OPEN 7");
    everythingAddsUp();
  }

  private List<Reply> tenTimes(String path, ObjectNode report) {
    List<Callable<Reply>> calls = new ArrayList<>();
    for (int call = 0; call < 10; call++) {
      ObjectNode one =
          sentAt(report.deepCopy(), START.plusSeconds(call))
              .put("retransmissionIndicator", call > 0);
      calls.add(() -> untilTaken(path, one));
    }
    List<Reply> answers = atTheSameTime(calls);
    assertThat(answers).allMatch(reply -> reply.status() < 300);
    return answers.stream().distinct().toList();
  }
}
