package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.platform.messaging.Envelope;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.node.ObjectNode;

class NotificationOnceIT extends NotificationCase {

  @Test
  void theSameEventTwiceAndAWorkerKilledAfterTheCallIsOneMessage() {
    itIs(NOON);
    String address = someEmail();
    Envelope warning = capEvent(accountWith(email(address)), "WARNING", "40");

    hears(warning);
    hears(warning);
    hears(warning, warning);
    deliverAll();
    owner()
        .update(
            "update notification set state = 'QUEUED', sent_at = null where tenant_id = ?",
            operator);
    deliverAll();

    assertThat(rows("type, state, attempts")).hasSize(1);
    assertThat(TestMessages.to(address))
        .singleElement()
        .satisfies(
            letter -> {
              assertThat(letter.subject()).isEqualTo("Your roaming costs are near the cap");
              assertThat(letter.body())
                  .startsWith("Hello Mira Thorne,\n\nyou have spent 40.00 EUR on roaming.")
                  .contains("At 50.00 EUR it stops", "starts on 1 February 2027")
                  .endsWith("Test");
            });
  }

  @Test
  void anAnswerThatIsLostIsAskedForAgainAndIsNoSecondMessage() {
    itIs(NOON);
    String account = accountWith(email(TestMessages.ANSWER_LOST));
    int before = TestMessages.to(TestMessages.ANSWER_LOST).size();

    hears(capEvent(account, "REACHED", "50"));
    deliverAll();
    assertThat(rows("state, attempts")).containsExactly("PLANNED 1");
    itIs("2027-01-20T11:01:00Z");
    notifications.sendWhatIsDue();
    deliverAll();

    assertThat(rows("state, attempts")).containsExactly("PLANNED 2");
    assertThat(TestMessages.to(TestMessages.ANSWER_LOST)).hasSize(before + 1);
  }

  @Test
  void aProviderThatIsAwayIsTriedSixTimesInHalfAnHour() {
    itIs(NOON);
    hears(capEvent(accountWith(email("down@example.com")), "REACHED", "50"));

    int[] minutes = {0, 1, 3, 7, 15, 25};
    for (int minute : minutes) {
      itIs("2027-01-20T11:%02d:00Z".formatted(minute));
      notifications.sendWhatIsDue();
      deliverAll();
    }

    assertThat(rows("state, reason, attempts")).containsExactly("FAILED PROVIDER_AWAY 6");
  }

  @Test
  void twoWorkersWithTheSameJobSendOneMessage() throws Exception {
    itIs(NOON);
    String address = someEmail();
    hears(capEvent(accountWith(email(address)), "REACHED", "50"));
    UUID id = UUID.fromString(rows("id").getFirst());
    Callable<Void> work =
        () -> {
          deliver(id);
          return null;
        };

    try (ExecutorService workers = Executors.newFixedThreadPool(2)) {
      for (var done : workers.invokeAll(List.of(work, work))) {
        done.get();
      }
    }

    assertThat(rows("state, attempts")).containsExactly("SENT 1");
    assertThat(TestMessages.to(address)).hasSize(1);
  }

  @Test
  void aJobThatIsLostIsMadeAgainAfterAnHour() {
    itIs(NOON);
    hears(capEvent(accountWith(email(someEmail())), "REACHED", "50"));
    assertThat(jobs("notification.urgent")).isEqualTo(1);

    itIs("2027-01-20T11:59:00Z");
    notifications.sendWhatIsDue();
    assertThat(jobs("notification.urgent")).isEqualTo(1);
    itIs("2027-01-20T12:00:00Z");
    notifications.sendWhatIsDue();

    assertThat(jobs("notification.urgent")).isEqualTo(2);
    assertThat(jobs("notification.send")).isZero();
  }

  @Test
  void aMessageThatWaitedLongerThanADayIsNotSentAnyMore() {
    itIs(NOON);
    hears(capEvent(accountWith(email("down@example.com")), "REACHED", "50"));
    deliverAll();

    itIs("2027-01-21T11:00:01Z");
    notifications.sendWhatIsDue();
    deliverAll();

    assertThat(rows("state, reason, attempts")).containsExactly("SUPPRESSED TOO_OLD 1");
  }

  @Test
  void aProviderThatDoesNotKnowOurLoginIsAskedAgain() {
    itIs(NOON);
    hears(capEvent(accountWith(email(TestMessages.LOGIN_REFUSED)), "REACHED", "50"));
    deliverAll();

    assertThat(rows("state, attempts")).containsExactly("PLANNED 1");
  }

  @Test
  void anEventWithoutAValueIsVisibleAndNeverAGapInTheText() {
    itIs(NOON);
    Envelope event = capEvent(accountWith(email(someEmail())), "REACHED", "50");
    ((ObjectNode) event.data()).remove("limit");

    hears(event);

    assertThat(rows("state, reason")).containsExactly("FAILED VALUE_MISSING");
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      textBlock =
          """
          cap.threshold-crossed     | {"kind":"EXTRA","used":"100"}                | cap-extra         | spent 100.00 EUR on roaming
          balance.threshold-crossed | {"ratio":"1"}                                | allowance-100     | your allowance of 10 GiB is used up
          balance.exhausted         | {"limit":"200","currency":"EUR"}             | balance-exhausted | credit limit of 200.00 EUR
          period.renewal-failed     | {"offer":"Pocket 10","price":"9.99","available":"4.2","currency":"EUR"} | renewal-failed | Pocket 10 costs 9.99 EUR for the new period, and your balance is 4.20 EUR
          """)
  void everyEventHasItsMessage(String type, String values, String message, String text) {
    itIs(NOON);
    String address = someEmail();
    String account = accountWith(email(address));
    ObjectNode data =
        type.startsWith("cap") ? cap(account, "EXTRA", "100") : allowance(account, "1");
    data.setAll((ObjectNode) JSON.readTree(values));

    hears(new Envelope(UUID.randomUUID(), type, 1, operator, clock().instant(), account, data));
    deliverAll();

    assertThat(rows("type, state")).containsExactly(message + " SENT");
    assertThat(TestMessages.to(address))
        .singleElement()
        .satisfies(letter -> assertThat(letter.body()).contains(text));
  }

  @Test
  void theJobOfEachMinuteNeedsNoMoreRoundTripsForFifty() {
    owner().update("delete from notification where tenant_id <> ?", operator);
    itIs("2027-01-20T22:00:00Z");
    String account = accountWith(email(someEmail()));
    hears(allowanceEvent(account));
    itIs("2027-01-21T07:00:00Z");
    int one = trips.during(notifications::sendWhatIsDue);
    itIs("2027-01-21T22:00:00Z");
    hears(
        IntStream.range(0, 50)
            .mapToObj(place -> allowanceEvent(accountWith(email(someEmail()))))
            .toArray(Envelope[]::new));
    itIs("2027-01-22T07:00:00Z");

    int fifty = trips.during(notifications::sendWhatIsDue);

    assertThat(rows("state")).hasSize(51).containsOnly("QUEUED");
    assertThat(fifty).as(String.join("\n", trips.seen())).isEqualTo(one);
  }

  private int jobs(String queue) {
    return owner()
        .queryForObject(
            "select count(*) from outbox_event where tenant_id = ? and target = ?",
            Integer.class,
            operator,
            queue);
  }

  @Test
  void aRefusedAddressIsNotTriedAgain() {
    itIs(NOON);
    hears(capEvent(accountWith(email("refused@example.com")), "REACHED", "50"));
    deliverAll();

    assertThat(rows("state, reason, attempts")).containsExactly("FAILED REFUSED 1");
  }

  @Test
  void aCustomerWithoutAnAddressIsVisible() {
    itIs(NOON);
    String account = accountWith();
    hears(capEvent(account, "REACHED", "50"));

    assertThat(messagesOf(account).body().at("/items/0/reason").asString()).isEqualTo("NO_ADDRESS");
  }

  @Test
  void anUrgentMessageGoesToThePhoneAndTheOthersToTheEmail() {
    itIs(NOON);
    String address = someEmail();
    String account = accountWith(email(address), contact("PHONE", "+999 555 0100"));

    hears(capEvent(account, "WARNING", "40"), allowanceEvent(account));

    assertThat(rows("type, channel, state"))
        .containsExactlyInAnyOrder("cap-80 SMS QUEUED", "allowance-80 EMAIL QUEUED");
  }

  @Test
  void aWeekOfOldEventsIsKeptQuiet() {
    itIs("2027-01-19T10:00:00Z");
    String account = accountWith(email(someEmail()));
    Envelope old = capEvent(account, "WARNING", "40");
    itIs(NOON);

    hears(old);

    assertThat(rows("state, reason")).containsExactly("SUPPRESSED TOO_OLD");
  }

  @Test
  void fiftyEventsNeedNoMoreRoundTripsThanOne() {
    itIs(NOON);
    String first = accountWith(email(someEmail()));
    String second = accountWith(email(someEmail()));
    hears(capEvent(first, "WARNING", "40"));
    int one = trips.during(() -> hears(capEvent(first, "WARNING", "41")));
    Envelope[] many =
        IntStream.range(0, 50)
            .mapToObj(place -> capEvent(place % 2 == 0 ? first : second, "WARNING", "4" + place))
            .toArray(Envelope[]::new);

    int fifty = trips.during(() -> hears(many));

    assertThat(fifty).as(String.join("\n", trips.seen())).isEqualTo(one);
  }
}
