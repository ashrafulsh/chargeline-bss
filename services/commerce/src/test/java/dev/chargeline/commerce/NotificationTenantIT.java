package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

class NotificationTenantIT extends NotificationCase {

  @Test
  void anEventNeverUsesTheTextOfAnotherOperator() {
    itIs(NOON);
    UUID one = operator;
    change(template("cap-80", "EMAIL"), "Ours alone", "Only {{operator}} writes like this.");
    UUID other = newOperator();
    operator = other;
    String address = someEmail();
    String account = accountWith(email(address));

    hears(capEvent(account, "WARNING", "40"));
    deliverAll();

    assertThat(TestMessages.to(address))
        .singleElement()
        .satisfies(
            letter ->
                assertThat(letter.subject()).isEqualTo("Your roaming costs are near the cap"));
    operator = one;
    assertThat(messagesOf(account).status()).isEqualTo(404);
    assertThat(rows("id")).isEmpty();
  }

  @Test
  void anEventAboutAnAccountOfSomebodyElseSendsNothing() {
    itIs(NOON);
    String account = accountWith(email(someEmail()));
    operator = newOperator();

    hears(capEvent(account, "WARNING", "40"));

    assertThat(rows("id")).isEmpty();
  }

  @Test
  void aCustomerReadsTheMessagesOfTheOwnAccountOnly() {
    itIs(NOON);
    String account = accountWith(email(someEmail()));
    String stranger = accountWith(email(someEmail()));
    hears(capEvent(account, "WARNING", "40"));
    String login = ownLogin(account(account).body().get("customerId").asString());

    Answer own = callWith(login, HttpMethod.GET, ACCOUNTS + account + "/notifications", null, null);
    Answer strange =
        callWith(login, HttpMethod.GET, ACCOUNTS + stranger + "/notifications", null, null);

    assertThat(own.status()).isEqualTo(200);
    assertThat(own.body().get("items")).hasSize(1);
    assertThat(strange.status()).isEqualTo(404);
  }
}
