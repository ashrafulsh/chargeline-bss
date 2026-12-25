package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.chargeline.platform.test.EventContract;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class AccountEventIT extends CustomerTest {

  @Test
  void aNewAccountIsToldWithoutAnythingPrivate() {
    itIs("2027-01-10T09:00:00Z");
    Answer mira = customer(mira());

    ConsumerRecord<String, String> event = events(1).getFirst();
    JsonNode data = EventContract.dataOf(event.value(), "account.created", 1);

    assertThat(event.key()).isEqualTo(mira.body().at("/accounts/0/id").asString());
    assertThat(data)
        .isEqualTo(
            JSON.readTree(
                """
                {"accountId":"%s","customerId":"%s","customerName":"Mira Thorne","version":1,
                 "number":"TT-100001","kind":"POSTPAID","currency":"EUR","zone":"Europe/Berlin",
                 "cycleDay":1,"paymentTermsDays":14,"creditLimit":"200","segment":"CONSUMER",
                 "state":"OPEN","openedAt":"2027-01-10T09:00:00Z"}
                """
                    .formatted(event.key(), mira.id())));
    assertThat(withoutChance(event.value()))
        .doesNotContain("@")
        .doesNotContain("1990")
        .doesNotContain("Harbour");
  }

  @Test
  void aNewNameReachesEveryAccountWithALaterVersion() {
    Answer company = customer(company("Brackwater"));
    open(company.id(), prepaid());
    open(company.id(), prepaid());

    changeCustomer(customer(company.id()), "{\"name\":\"Brackwater Logistics\"}");

    List<JsonNode> renamed =
        events(4).subList(2, 4).stream()
            .map(event -> EventContract.dataOf(event.value(), "account.changed", 1))
            .toList();
    assertThat(renamed)
        .allMatch(data -> data.get("customerName").asString().equals("Brackwater Logistics"))
        .allMatch(data -> data.get("version").asInt() == 2)
        .extracting(data -> data.get("number").asString())
        .containsExactlyInAnyOrder("TT-200001", "TT-200002");
  }

  @Test
  void aNewCycleDayIsToldWithTheDayItCountsFrom() {
    itIs("2027-01-10T09:00:00Z");
    Answer mira = customer(mira());
    changeAccount(account(mira.body().at("/accounts/0/id").asString()), "{\"cycleDay\":15}");

    JsonNode data = EventContract.dataOf(events(2).getLast().value(), "account.changed", 1);

    assertThat(data.get("cycleDay").asInt()).isEqualTo(1);
    assertThat(data.get("nextCycleDay").asInt()).isEqualTo(15);
    assertThat(data.get("nextCycleFrom").asString()).isEqualTo("2027-02-01");
  }

  @Test
  void aLaterEventStillNamesTheDayFromWhichTheNewCycleDayCounts() {
    itIs("2027-01-10T09:00:00Z");
    String account = customer(mira()).body().at("/accounts/0/id").asString();
    changeAccount(account(account), "{\"cycleDay\":15}");
    itIs("2027-02-05T09:00:00Z");
    changeAccount(account(account), "{\"paymentTermsDays\":21}");

    JsonNode data = EventContract.dataOf(events(3).getLast().value(), "account.changed", 1);

    assertThat(data.get("cycleDay").asInt()).isEqualTo(15);
    assertThat(data.get("cycleFrom").asString()).isEqualTo("2027-02-01");
    assertThat(data.has("nextCycleDay")).isFalse();
  }

  private List<ConsumerRecord<String, String>> events(int atLeast) {
    return await()
        .atMost(Duration.ofSeconds(60))
        .until(
            () ->
                events(operator).stream()
                    .sorted(Comparator.comparingInt(AccountEventIT::version))
                    .toList(),
            found -> found.size() >= atLeast);
  }

  private static int version(ConsumerRecord<String, String> event) {
    return JSON.readTree(event.value()).at("/data/version").asInt();
  }
}
