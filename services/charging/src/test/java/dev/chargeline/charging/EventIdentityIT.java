package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.platform.test.TestCertificates;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

class EventIdentityIT extends NetworkTest {

  private static final Instant NOON = Instant.parse("2027-01-05T10:00:00Z");
  private static final long ID = 4711;

  private UUID line;

  @BeforeEach
  void aLineWithMoney() {
    itIs("2027-01-05T10:00:30Z");
    line = lineWith("0.00", 1, false, "5.00");
  }

  @Test
  void aMessageIsPaidAtOnceAndLeavesNothingOpen() {
    Reply reply = send(BASE, message(line, ID, NOON, NOON));

    assertThat(reply.status()).as(String.valueOf(reply.body())).isEqualTo(201);
    assertThat(group(reply).get("resultCode").asString()).isEqualTo("SUCCESS");
    assertThat(group(reply).has("grantedUnit")).isFalse();
    assertThat(sessions(line)).containsExactly("RELEASED 0");
    assertThat(purse(line)).isEqualTo("5.000000 0.060000 0.000000");
    JsonNode charge = sent("charge.recorded").getLast();
    assertThat(charge.get("source").asString()).isEqualTo("EVENT");
    assertThat(charge.get("net").asString()).isEqualTo("0.050000");
    everythingAddsUp();
  }

  @Test
  void messagesWithOneIdAreChargedOneByOneAndAProvenRetryIsNot() {
    for (int second = 0; second < 3; second++) {
      take(message(line, ID, NOON.plusSeconds(second), NOON.plusSeconds(second)));
    }
    assertThat(charges(line)).isEqualTo(3);

    Instant last = NOON.plusSeconds(2);
    Reply again = take(message(line, ID, last.plusSeconds(20), last), true);
    assertThat(charges(line)).isEqualTo(3);
    assertThat(again.location()).isEqualTo(take(message(line, ID, last, last)).location());

    take(message(line, ID, last.plusSeconds(30), last.plusSeconds(10)), true);
    assertThat(charges(line)).isEqualTo(4);
    assertThat(anomalies(line)).containsExactly("RETRY_NOT_PROVEN");
    everythingAddsUp();
  }

  @Test
  void aRetryIsKnownAmongManyMessagesWithTheSameId() {
    for (int second = 0; second < 25; second++) {
      itIs(NOON.plusSeconds(second).toString());
      take(message(line, ID, NOON.plusSeconds(second), NOON.plusSeconds(second)));
    }

    take(message(line, ID, NOON.plusSeconds(28), NOON), true);

    assertThat(charges(line)).isEqualTo(25);
  }

  @Test
  void messagesWithoutAnIdAreChargedOneByOne() {
    for (int second = 0; second < 3; second++) {
      take(message(line, null, NOON.plusSeconds(second), NOON.plusSeconds(second)));
    }
    take(message(line, null, NOON.plusSeconds(2), NOON.plusSeconds(2)));

    assertThat(charges(line)).isEqualTo(3);
  }

  @Test
  void aRetryWithoutProofIsChargedAndMarked() {
    networkFunction = register(operator, TestCertificates.CLIENT, false);
    take(message(line, null, NOON, NOON));

    take(message(line, null, NOON.plusSeconds(20), NOON), true);

    assertThat(charges(line)).isEqualTo(2);
    assertThat(anomalies(line)).containsExactly("RETRY_NOT_PROVEN");
  }

  @Test
  void twoRetriesWithoutATimeOfUseProveNothing() {
    take(message(line, ID, NOON, null));

    take(message(line, ID, NOON.plusSeconds(20), null), true);

    assertThat(charges(line)).isEqualTo(2);
  }

  @Test
  void aRetryThatComesAfterAMinuteIsNotProvenAnyMore() {
    take(message(line, ID, NOON, NOON));
    itIs("2027-01-05T10:01:31Z");

    take(message(line, ID, NOON.plusSeconds(80), NOON), true);

    assertThat(charges(line)).isEqualTo(2);
  }

  @Test
  void theNetworkHearsThatNobodyPays() {
    UUID poor = lineWith("0.00", 1, false, "0");

    Reply reply = send(BASE, message(poor, ID, NOON, NOON));

    assertThat(reply.status()).isEqualTo(201);
    assertThat(group(reply).get("resultCode").asString()).isEqualTo("QUOTA_LIMIT_REACHED");
    assertThat(unfunded()).containsExactly("FUNDS 1");
    assertThat(charges(poor)).isZero();
  }

  @Test
  void aSuspendedLineIsRefusedButPays() {
    owner().update("update charged_subscription set suspended = true where id = ?", line);

    for (int time = 0; time < 2; time++) {
      Reply reply = send(BASE, message(line, ID, NOON, NOON));
      assertThat(reply.status()).isEqualTo(403);
      assertThat(reply.cause()).isEqualTo("END_USER_REQUEST_REJECTED");
    }

    assertThat(charges(line)).isEqualTo(1);
  }

  @Test
  void anEventNeedsItsKindItsUseAndTheRightCall() {
    ObjectNode kindless = message(line, ID, NOON, NOON);
    kindless.remove("oneTimeEventType");
    ObjectNode empty = message(line, ID, NOON, NOON);
    empty.remove("multipleUnitUsage");
    ObjectNode asksOnly = message(line, ID, NOON, NOON);
    asksOnly.remove("multipleUnitUsage");
    asking(asksOnly, 40);
    for (ObjectNode report : List.of(kindless, empty, asksOnly)) {
      assertThat(send(BASE, report).cause()).isEqualTo("CHARGING_FAILED");
    }
    String path = BASE + "/" + UUID.randomUUID();
    for (String call : List.of("/update", "/release")) {
      assertThat(send(path + call, message(line, ID, NOON, NOON)).status()).isEqualTo(400);
    }
    assertThat(sessions(line)).isEmpty();
    assertThat(charges(line)).isZero();
  }

  @Test
  void messagesOfAStrangerAreKeptOneByOne() {
    UUID stranger = UUID.randomUUID();
    for (int second : List.of(0, 1, 1)) {
      Instant sent = NOON.plusSeconds(second);
      assertThat(send(BASE, message(stranger, null, sent, sent)).status()).isEqualTo(404);
    }

    assertThat(unfunded()).containsExactly("NO_LINE 1", "NO_LINE 1");
  }

  private Reply take(ObjectNode report) {
    return take(report, false);
  }

  private Reply take(ObjectNode report, boolean isAgain) {
    Reply reply = send(BASE, report.put("retransmissionIndicator", isAgain));
    assertThat(reply.status()).as(String.valueOf(reply.body())).isEqualTo(201);
    return reply;
  }
}
