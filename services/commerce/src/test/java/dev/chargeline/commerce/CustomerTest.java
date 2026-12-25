package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.platform.test.LocalServices;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

abstract class CustomerTest extends CatalogTest {

  static final String CUSTOMERS = "/api/commerce/v1/customers";
  static final String LOOKUPS = "/api/commerce/v1/customer-lookups";
  static final String ACCOUNTS = "/api/commerce/v1/accounts/";
  static final String TOPIC = "commerce.account.v1";
  private static final Pattern CHANCE =
      Pattern.compile("\\p{XDigit}{8}(-\\p{XDigit}{4}){3}-\\p{XDigit}{12}|\\.\\d+Z");

  static String withoutChance(String text) {
    return CHANCE.matcher(text).replaceAll("");
  }

  static ObjectNode person(String name) {
    return (ObjectNode)
        JSON.readTree(
            """
            {"kind":"INDIVIDUAL","name":"%s","segment":"CONSUMER","contacts":[]}
            """
                .formatted(name));
  }

  static ObjectNode company(String name) {
    return person(name).put("kind", "ORGANISATION").put("segment", "BUSINESS");
  }

  static ObjectNode withParent(ObjectNode company, String parent) {
    return company.put("parentId", parent);
  }

  static ObjectNode mira() {
    return (ObjectNode)
        JSON.readTree(
            """
            {"kind":"INDIVIDUAL","name":"Mira Thorne","segment":"CONSUMER","birthDate":"1990-04-12",
             "documentNumber":"L01X00T47",
             "contacts":[
               {"kind":"EMAIL","value":"Mira@example.com"},
               {"kind":"PHONE","value":"+999 555 0100"},
               {"kind":"ADDRESS","address":{"lines":["Harbour Lane 7"],"postalCode":"20457",
                "city":"Fieldport","country":"DE"}}],
             "account":{"kind":"POSTPAID","cycleDay":1}}
            """);
  }

  static ObjectNode contact(String kind, String value) {
    return JSON.createObjectNode().put("kind", kind).put("value", value);
  }

  static ObjectNode prepaid() {
    return JSON.createObjectNode().put("kind", "PREPAID").put("cycleDay", 1);
  }

  static ObjectNode changes(String json) {
    return (ObjectNode) JSON.readTree(json);
  }

  Answer agent(HttpMethod method, String path, String tag, Object body) {
    return call("agent", method, path, tag, body);
  }

  Answer supervisor(HttpMethod method, String path, String tag, Object body) {
    return call("agent-supervisor", method, path, tag, body);
  }

  Answer customer(ObjectNode body) {
    Answer created = agent(HttpMethod.POST, CUSTOMERS, null, body);
    assertThat(created.status()).as(String.valueOf(created.body())).isEqualTo(201);
    return created;
  }

  Answer customer(String id) {
    return agent(HttpMethod.GET, CUSTOMERS + "/" + id, null, null);
  }

  Answer changeCustomer(Answer read, String json) {
    return agent(HttpMethod.PATCH, CUSTOMERS + "/" + read.id(), read.tag(), changes(json));
  }

  Answer open(String customer, ObjectNode account) {
    return agent(HttpMethod.POST, CUSTOMERS + "/" + customer + "/accounts", null, account);
  }

  Answer account(String id) {
    return agent(HttpMethod.GET, ACCOUNTS + id, null, null);
  }

  Answer changeAccount(Answer read, String json) {
    return agent(HttpMethod.PATCH, ACCOUNTS + read.id(), read.tag(), changes(json));
  }

  Answer closed(Answer customer) {
    for (JsonNode account : customer(customer.id()).body().get("accounts")) {
      Answer left =
          changeAccount(account(account.get("id").asString()), "{\"state\":\"FINAL_BILLING\"}");
      assertThat(changeAccount(left, "{\"state\":\"CLOSED\"}").status()).isEqualTo(200);
    }
    Answer closed = changeCustomer(customer(customer.id()), "{\"state\":\"CLOSED\"}");
    assertThat(closed.status()).as(String.valueOf(closed.body())).isEqualTo(200);
    return closed;
  }

  String ownLogin(String customer) {
    return LocalServices.identity()
        .token(
            Map.of(
                "tenant_id",
                operator.toString(),
                "roles",
                List.of("customer"),
                "customer_id",
                customer));
  }

  long audited(String action) {
    return inside(
        () ->
            database
                .sql("select count(*) from audit_entry where action = ?")
                .param(action)
                .query(Long.class)
                .single());
  }

  static List<ConsumerRecord<String, String>> events(UUID operator) {
    return events(TOPIC, operator);
  }

  static List<ConsumerRecord<String, String>> events(String topic, UUID operator) {
    List<ConsumerRecord<String, String>> found = new ArrayList<>();
    try (KafkaConsumer<String, String> reader =
        new KafkaConsumer<>(
            Map.of(
                "bootstrap.servers",
                LocalServices.kafkaAddress(),
                "key.deserializer",
                StringDeserializer.class,
                "value.deserializer",
                StringDeserializer.class))) {
      List<TopicPartition> partitions =
          reader.partitionsFor(topic).stream()
              .map(partition -> new TopicPartition(topic, partition.partition()))
              .toList();
      reader.assign(partitions);
      reader.seekToBeginning(partitions);
      Map<TopicPartition, Long> ends = reader.endOffsets(partitions);
      while (partitions.stream().anyMatch(part -> reader.position(part) < ends.get(part))) {
        reader
            .poll(Duration.ofMillis(200))
            .forEach(
                message -> {
                  if (message.value().contains(operator.toString())) {
                    found.add(message);
                  }
                });
      }
    }
    return found;
  }
}
