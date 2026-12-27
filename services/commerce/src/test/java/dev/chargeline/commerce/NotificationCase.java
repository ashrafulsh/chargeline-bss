package dev.chargeline.commerce;

import dev.chargeline.commerce.application.Notifications;
import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.messaging.Envelope;
import dev.chargeline.platform.messaging.EventConsumer;
import dev.chargeline.platform.test.EventContract;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.SmartLifecycle;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

abstract class NotificationCase extends CustomerTest {

  static final String TEMPLATES = "/api/commerce/v1/notification-templates";
  static final String NOON = "2027-01-20T11:00:00Z";

  private static SmartLifecycle workers;

  @Autowired List<EventConsumer> consumers;
  @Autowired Notifications notifications;

  @BeforeEach
  void theTestIsTheWorker(@Autowired List<SmartLifecycle> all) {
    workers =
        all.stream()
            .filter(one -> one.getClass().getSimpleName().equals("JobWorkers"))
            .findFirst()
            .orElseThrow();
    workers.stop();
  }

  @AfterAll
  static void theWorkersGoOn() {
    workers.start();
  }

  String accountWith(ObjectNode... contacts) {
    return accountOf("Mira Thorne", contacts);
  }

  String accountOf(String name, ObjectNode... contacts) {
    ObjectNode wanted = person("Mira Thorne").put("name", name).put("birthDate", "1990-04-12");
    ArrayNode list = (ArrayNode) wanted.get("contacts");
    List.of(contacts).forEach(list::add);
    wanted.putObject("account").put("kind", "POSTPAID").put("cycleDay", 1);
    Answer customer = customer(wanted);
    return customer.body().at("/accounts/0/id").asString();
  }

  static String someEmail() {
    return "m" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
  }

  static ObjectNode email(String address) {
    return contact("EMAIL", address);
  }

  static ObjectNode cap(String account, String kind, String used) {
    return (ObjectNode)
        JSON.readTree(
            """
            {"accountId":"%s","customerId":"%s","bucketId":"%s","code":"ROAMING","kind":"%s",
             "limit":"50","used":"%s","currency":"EUR","lifted":false,
             "validTo":"2027-01-31T23:00:00Z","crossedAt":"2027-01-20T11:00:00Z"}
            """
                .formatted(account, UUID.randomUUID(), UUID.randomUUID(), kind, used));
  }

  static ObjectNode allowance(String account, String ratio) {
    return (ObjectNode)
        JSON.readTree(
            """
            {"accountId":"%s","customerId":"%s","bucketId":"%s","unit":"BYTE","ratingGroups":[10],
             "ratio":"%s","granted":"10737418240","used":"8589934592",
             "validFrom":"2026-12-31T23:00:00Z","validTo":"2027-01-31T23:00:00Z",
             "crossedAt":"2027-01-20T11:00:00Z"}
            """
                .formatted(account, UUID.randomUUID(), UUID.randomUUID(), ratio));
  }

  Envelope event(String type, ObjectNode data) {
    EventContract.check(type, 1, data);
    return new Envelope(
        UUID.randomUUID(),
        type,
        1,
        operator,
        clock().instant(),
        data.get("accountId").asString(),
        data);
  }

  Envelope capEvent(String account, String kind, String used) {
    return event("cap.threshold-crossed", cap(account, kind, used));
  }

  Envelope allowanceEvent(String account) {
    return event("balance.threshold-crossed", allowance(account, "0.8"));
  }

  void hears(Envelope... events) {
    EventConsumer listener =
        consumers.stream()
            .filter(one -> one.name().equals("commerce-notifications"))
            .findFirst()
            .orElseThrow();
    inside(
        () -> {
          listener.handle(List.of(events));
          return null;
        });
  }

  void deliverAll() {
    for (UUID id :
        inside(
            () ->
                database
                    .sql("select id from notification where state = 'QUEUED' order by id")
                    .query(UUID.class)
                    .list())) {
      deliver(id);
    }
  }

  void deliver(UUID id) {
    TenantContext.call(
        operator,
        () -> {
          notifications.deliver(id);
          return null;
        });
  }

  List<String> rows(String columns) {
    return inside(
        () ->
            database
                .sql("select concat_ws(' ', " + columns + ") from notification order by id")
                .query(String.class)
                .list());
  }

  Answer messagesOf(String account) {
    return agent(HttpMethod.GET, ACCOUNTS + account + "/notifications", null, null);
  }

  Answer admin(HttpMethod method, String path, String tag, Object body) {
    return call("tenant-admin", method, path, tag, body);
  }

  Answer template(String type, String channel) {
    Answer all = admin(HttpMethod.GET, TEMPLATES, null, null);
    return new Answer(
        all.status(),
        null,
        all.body()
            .get("items")
            .valueStream()
            .filter(one -> one.get("type").asString().equals(type))
            .filter(one -> one.get("channel").asString().equals(channel))
            .findFirst()
            .orElseThrow());
  }

  Answer change(Answer template, String subject, String body) {
    ObjectNode text = JSON.createObjectNode().put("body", body);
    if (subject != null) {
      text.put("subject", subject);
    }
    return admin(
        HttpMethod.PUT,
        TEMPLATES + "/" + template.id(),
        "\"" + template.body().get("version").asInt() + "\"",
        text);
  }
}
