package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ChargingIdReusedIT extends NetworkTest {

  private static final Instant START = Instant.parse("2027-01-05T10:00:00Z");
  private static final long TEN = 10 * MIB;

  private UUID line;
  private Reply first;

  @BeforeEach
  void aSessionThatWasNeverEnded() {
    itIs(START.toString());
    line = lineOf("POSTPAID", "0.00", 1000, false, "0");
    first = opens(START, false);
  }

  @Test
  void theIdStartsANewSessionLater() {
    for (Duration later :
        new Duration[] {Duration.ofMinutes(1), Duration.ofHours(1), Duration.ofDays(8)}) {
      long before = charged(line);
      Instant now = START.plus(later);
      itIs(now.toString());

      Reply next = opens(now, false);

      assertThat(next.location()).isNotEqualTo(first.location());
      Reply used =
          update(
              next,
              sentAt(asking(using(report(2), 10, 1, TEN), 10), now.plusSeconds(10))
                  .put("subscriberIdentifier", subscriber(line)));
      assertThat(used.status()).isEqualTo(200);
      assertThat(charged(line) - before).as("after " + later).isEqualTo(TEN);
    }
    assertThat(anomalies(line)).containsExactly("CHARGING_ID_REUSED", "CHARGING_ID_REUSED");
    everythingAddsUp();
  }

  @Test
  void aCreateThatIsSentAgainOpensNothing() {
    Instant now = START.plusSeconds(60);
    itIs(now.toString());

    Reply again = opens(now, true);

    assertThat(again.location()).isEqualTo(first.location());
    assertThat(again.body()).isEqualTo(first.body());
    assertThat(sessions(line)).containsExactly("OPEN 1");
    assertThat(allowance(line)).startsWith("0 104857600 ");
  }

  @Test
  void theSameMomentIsTheSameCreateWithoutTheMark() {
    itIs(START.plus(Duration.ofHours(3)).toString());

    assertThat(opens(START, false).location()).isEqualTo(first.location());
  }

  @Test
  void aCreateThatAsksForSomethingElseIsAnother() {
    Reply other =
        send(BASE, asking(asking(report(1), 10), 20).put("subscriberIdentifier", subscriber(line)));

    assertThat(other.location()).isNotEqualTo(first.location());
  }

  @Test
  void aSessionThatWasUsedIsNotTheAnswerToACreate() {
    itIs(START.plusSeconds(30).toString());
    update(first, asking(using(report(2), 10, 1, MIB), 10));

    assertThat(opens(START.plusSeconds(60), true).location()).isNotEqualTo(first.location());
  }

  @Test
  void afterTenMinutesTheMarkProvesNothing() {
    itIs(START.plusSeconds(601).toString());

    assertThat(opens(START.plusSeconds(601), true).location()).isNotEqualTo(first.location());
  }

  @Test
  void aRecordOfTheFirstSessionDoesNotPayForTheSecond() {
    release(first, sentAt(report(2), START.plusSeconds(1)));
    recorded(line, 4711L, 10, 100 * MIB, START, START.plusSeconds(600), true);
    Instant now = START.plusSeconds(900);
    itIs(now.toString());

    Reply next = opens(now, false);
    release(next, sentAt(using(report(2), 10, 1, 80 * MIB), now.plusSeconds(300)));

    assertThat(charged(line)).isEqualTo(180 * MIB);
  }

  private Reply opens(Instant sent, boolean isAgain) {
    Reply reply =
        send(
            BASE,
            sentAt(asking(report(1), 10), sent)
                .put("subscriberIdentifier", subscriber(line))
                .put("retransmissionIndicator", isAgain));
    assertThat(reply.status()).as(String.valueOf(reply.body())).isEqualTo(201);
    return reply;
  }
}
