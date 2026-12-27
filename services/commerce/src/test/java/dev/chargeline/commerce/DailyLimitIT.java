package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.platform.messaging.Envelope;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class DailyLimitIT extends NotificationCase {

  @Test
  void theEleventhOfADayIsSuppressedAndAnUrgentOneStillGoes() {
    itIs(NOON);
    String address = someEmail();
    String account = accountWith(email(address));

    hears(allowanceEvents(account, 7));
    hears(allowanceEvents(account, 5));
    hears(capEvent(account, "REACHED", "50"));
    deliverAll();

    assertThat(rows("type, state, reason")).filteredOn("allowance-80 SENT"::equals).hasSize(10);
    assertThat(rows("type, state, reason"))
        .filteredOn("allowance-80 SUPPRESSED DAILY_LIMIT"::equals)
        .hasSize(2);
    assertThat(rows("type, state, reason")).contains("cap-100 SENT");
    assertThat(TestMessages.to(address)).hasSize(11);
  }

  @Test
  void aNewLocalDayCountsFromTheStart() {
    itIs(NOON);
    String account = accountWith(email(someEmail()));
    hears(allowanceEvents(account, 11));

    itIs("2027-01-21T11:00:00Z");
    hears(allowanceEvents(account, 1));

    assertThat(rows("state")).filteredOn("SUPPRESSED"::equals).hasSize(1);
  }

  @Test
  void aMessageOfTheNightWaitsForTheMorningAndCountsForThatDay() {
    itIs("2027-01-20T22:30:00Z");
    String address = someEmail();
    String account = accountWith(email(address));

    hears(allowanceEvents(account, 1));
    hears(capEvent(account, "REACHED", "50"));
    deliverAll();

    assertThat(rows("type, state, local_day"))
        .containsExactlyInAnyOrder("allowance-80 PLANNED 2027-01-21", "cap-100 SENT 2027-01-20");
    itIs("2027-01-21T06:59:00Z");
    notifications.sendWhatIsDue();
    deliverAll();
    assertThat(TestMessages.to(address)).hasSize(1);
    itIs("2027-01-21T07:00:00Z");
    notifications.sendWhatIsDue();
    deliverAll();
    assertThat(TestMessages.to(address)).hasSize(2);
  }

  @Test
  void aCalmMessageThatIsStillQueuedAtNightGoesBackToTheMorning() {
    itIs(NOON);
    String address = someEmail();
    hears(allowanceEvents(accountWith(email(address)), 1));

    itIs("2027-01-20T21:00:00Z");
    deliverAll();

    assertThat(TestMessages.to(address)).isEmpty();
    assertThat(rows("state, attempts, send_after at time zone 'UTC'"))
        .containsExactly("PLANNED 0 2027-01-21 07:00:00");
  }

  @Test
  void whatFailedLeavesItsPlaceToOthers() {
    itIs(NOON);
    String account = accountWith(email("refused@example.com"));
    hears(allowanceEvents(account, 10));
    deliverAll();

    hears(allowanceEvents(account, 1));

    assertThat(rows("state")).filteredOn("FAILED"::equals).hasSize(10);
    assertThat(rows("state")).filteredOn("QUEUED"::equals).hasSize(1);
  }

  @Test
  void aRetryThatMovesToTheMorningCountsForThatDay() {
    itIs("2027-01-20T18:59:30Z");
    String account = accountWith(email("down@example.com"));
    hears(allowanceEvents(account, 10));
    deliverAll();

    assertThat(rows("state, local_day, send_after at time zone 'UTC'"))
        .hasSize(10)
        .containsOnly("PLANNED 2027-01-21 2027-01-21 07:00:00");
    itIs("2027-01-21T07:00:00Z");
    hears(allowanceEvents(account, 1));
    assertThat(rows("state")).filteredOn("SUPPRESSED"::equals).hasSize(1);
  }

  private Envelope[] allowanceEvents(String account, int count) {
    return IntStream.range(0, count)
        .mapToObj(place -> allowanceEvent(account))
        .toArray(Envelope[]::new);
  }
}
