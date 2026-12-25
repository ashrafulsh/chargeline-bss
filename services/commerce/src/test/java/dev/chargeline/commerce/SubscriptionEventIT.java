package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.chargeline.commerce.application.LineKeeper;
import dev.chargeline.platform.test.EventContract;
import java.time.Duration;
import java.util.List;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

class SubscriptionEventIT extends LineTest {

  @Autowired private LineKeeper keeper;

  @Test
  void everyStepOfAWorkingLineIsToldInOrder() {
    Answer line = line();
    itIs("2027-01-16T09:00:00Z");
    line = planChange(line, field35, "NEXT_CYCLE");
    assertThat(line.body().get("items")).hasSize(2);
    itIs("2027-02-01T09:00:00Z");
    keeper.work();
    settle();
    line = read(line);
    line = act(line, "suspend", "{\"reason\":\"CUSTOMER\"}");
    line = act(line, "resume", "{\"reason\":\"CUSTOMER\"}");
    act(line, "terminate", "{}");

    List<ConsumerRecord<String, String>> events = events(7);
    assertThat(events).allMatch(event -> event.key().equals(account));
    List<JsonNode> told = events.stream().map(event -> JSON.readTree(event.value())).toList();
    assertThat(told.stream().map(event -> step(event)).toList())
        .containsExactly(
            "account.created 1 OPEN -",
            "subscription.activated 3 ACTIVE 2027-01-10",
            "subscription.changed 4 ACTIVE 2027-02-01",
            "subscription.suspended 5 SUSPENDED 2027-02-01",
            "subscription.resumed 6 ACTIVE 2027-02-01",
            "subscription.changed 7 PENDING_TERMINATE 2027-02-01",
            "subscription.terminated 8 TERMINATED 2027-02-01",
            "account.changed 2 FINAL_BILLING -");
    events
        .subList(1, 7)
        .forEach(
            event ->
                EventContract.dataOf(
                    event.value(), JSON.readTree(event.value()).get("type").asString(), 1));
    assertThat(told.get(1).get("data").get("msisdn").asString()).isEqualTo("+9995500000");
    assertThat(told.get(1).get("data").get("supi").asString()).isEqualTo("imsi-999700000000000");
    assertThat(told.get(2).get("data").get("items")).hasSize(2);
    assertThat(told.get(6).get("data").get("items")).hasSize(2);
  }

  @Test
  void aLineThatEndsSoonAndIsSuspendedSaysSoWithoutTheReason() {
    Answer line = act(line(), "terminate", "{\"on\":\"2027-01-20\"}");
    line = act("agent-supervisor", line, "suspend", "{\"reason\":\"FRAUD\"}");
    act("agent-supervisor", line, "resume", "{\"reason\":\"FRAUD\"}");

    List<ConsumerRecord<String, String>> events = events(4);
    assertThat(
            events.stream()
                .skip(1)
                .map(event -> JSON.readTree(event.value()).get("data"))
                .map(data -> data.get("state").asString() + " " + data.path("suspended")))
        .containsExactly(
            "ACTIVE false",
            "PENDING_TERMINATE false",
            "PENDING_TERMINATE true",
            "PENDING_TERMINATE false");
    assertThat(events).noneMatch(event -> event.value().contains("FRAUD"));
  }

  private static String step(JsonNode event) {
    JsonNode data = event.get("data");
    return String.join(
        " ",
        event.get("type").asString(),
        data.get("version").asString(),
        data.get("state").asString(),
        data.path("effectiveLocalDate").asString("-"));
  }

  private List<ConsumerRecord<String, String>> events(int atLeast) {
    return await()
        .atMost(Duration.ofSeconds(60))
        .until(() -> events(operator), found -> found.size() > atLeast);
  }
}
