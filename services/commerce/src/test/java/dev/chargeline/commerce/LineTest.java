package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.chargeline.commerce.application.OrderEngine;
import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.test.LocalServices;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import tools.jackson.databind.node.ObjectNode;

abstract class LineTest extends CustomerTest {

  static final String LINES = "/api/commerce/v1/subscriptions";
  static final String NUMBERS = "/api/commerce/v1/numbers";
  static final String SIMS = "/api/commerce/v1/sims";

  static final String ORDERS = "/api/commerce/v1/orders";
  static final String OPEN_WORK =
      """
      select count(*) from order_task t
        join product_order r on r.id = t.order_id
       where t.state = 'RUNNING' or t.undo_state = 'OPEN'
          or (t.state = 'READY' and r.state in ('ACKNOWLEDGED', 'IN_PROGRESS'))
      """;

  private static final Set<String> BY_ITSELF = Set.of("suspend", "resume");
  private static final MediaType CSV = MediaType.parseMediaType("text/csv");

  @Autowired OrderEngine engine;
  Answer mira;
  String account;
  String field20;
  String field35;

  @BeforeEach
  void miraWantsALine() {
    itIs("2027-01-10T09:00:00Z");
    mira = customer(mira());
    account = mira.body().at("/accounts/0/id").asString();
    field20 = offer("LK-POST-20", "POSTPAID");
    field35 = offer("LK-POST-35", "POSTPAID");
    stock(5);
  }

  String offer(String code, String kind, String... requires) {
    ObjectNode terms = terms("20.00");
    terms.put("speedProfile", speedOf(code));
    terms.set("requiresCodes", JSON.valueToTree(List.of(requires)));
    if (kind.equals("ADDON") || kind.equals("BROADBAND")) {
      terms.putArray("usagePrices");
      terms.putArray("allowances");
    }
    Answer saved = save(create(code, kind), terms);
    assertThat(saved.status()).as(String.valueOf(saved.body())).isEqualTo(200);
    Answer published = publish(saved);
    assertThat(published.status()).as(String.valueOf(published.body())).isEqualTo(200);
    return published.id();
  }

  String speedOf(String code) {
    return "MB-50";
  }

  void stock(int size) {
    assertThat(importing(NUMBERS, numbers(size)).status()).isEqualTo(200);
    assertThat(importing(SIMS, cards(size)).status()).isEqualTo(200);
  }

  static String numbers(int size) {
    return IntStream.range(0, size)
        .mapToObj("+99955%05d"::formatted)
        .collect(Collectors.joining("\n", "number\n", "\n"));
  }

  static String cards(int size) {
    return IntStream.range(0, size)
        .mapToObj(place -> "89999000000000%04d,imsi-99970000000%04d".formatted(place, place))
        .collect(Collectors.joining("\n", "iccid,supi\n", "\n"));
  }

  Answer importing(String kind, String csv) {
    return callWith(as("order-operator"), HttpMethod.POST, kind + "/import", null, CSV, csv);
  }

  Answer reserve(String wish) {
    return agent(HttpMethod.POST, NUMBERS + "/reservations", null, wish);
  }

  String otherAgent() {
    return LocalServices.identity()
        .token(
            Map.of(
                "tenant_id",
                operator.toString(),
                "roles",
                List.of("agent"),
                "preferred_username",
                "other.person"));
  }

  String heldNumber() {
    Answer held = reserve("{\"count\":1}");
    assertThat(held.status()).as(String.valueOf(held.body())).isEqualTo(201);
    return held.body().at("/numbers/0/id").asString();
  }

  String freeCard() {
    return agent(HttpMethod.GET, SIMS + "?state=AVAILABLE&limit=1", null, null)
        .body()
        .at("/items/0/id")
        .asString();
  }

  void work() {
    TenantContext.call(
        operator,
        () -> {
          engine.workForOne();
          return null;
        });
  }

  void settle() {
    await()
        .atMost(Duration.ofSeconds(90))
        .pollInterval(Duration.ofMillis(50))
        .until(
            () -> {
              work();
              return count(OPEN_WORK) == 0;
            });
  }

  Answer newLine(String account, String offer, String number, String card) {
    return newLine(
        account,
        JSON.createObjectNode()
            .put("offeringVersionId", offer)
            .put("numberId", number)
            .put("simId", card));
  }

  Answer newLine(String account, ObjectNode wish) {
    Answer order = lineOrdered(account, wish);
    return order.status() == 202 ? lineMade(order) : order;
  }

  Answer lineOrdered(String account, ObjectNode wish) {
    Answer order =
        agent(HttpMethod.POST, ORDERS, null, JSON.createObjectNode().put("accountId", account));
    if (order.status() == 201) {
      ObjectNode body = JSON.createObjectNode();
      body.putArray("items").add(wish.put("action", "ADD"));
      order = itemsOf(order, body);
    }
    for (String step : List.of("preview", "submit")) {
      if (order.status() == 200) {
        order = agent(HttpMethod.POST, ORDERS + "/" + order.id() + "/" + step, order.tag(), null);
      }
    }
    return order;
  }

  void draftsAreEmptied() {
    ObjectNode nothing = JSON.createObjectNode();
    nothing.putArray("items");
    for (String id :
        texts(agent(HttpMethod.GET, ORDERS + "?state=DRAFT", null, null), "items", "id")) {
      Answer draft = agent(HttpMethod.GET, ORDERS + "/" + id, null, null);
      assertThat(itemsOf(draft, nothing).status()).isEqualTo(200);
    }
  }

  private Answer itemsOf(Answer draft, ObjectNode body) {
    return agent(HttpMethod.PUT, ORDERS + "/" + draft.id() + "/items", draft.tag(), body);
  }

  Answer lineMade(Answer order) {
    settle();
    Answer done = agent(HttpMethod.GET, ORDERS + "/" + order.id(), null, null);
    assertThat(state(done)).as(String.valueOf(done.body())).isEqualTo("COMPLETED");
    return agent(
        HttpMethod.GET,
        LINES + "/" + done.body().at("/items/0/subscriptionId").asString(),
        null,
        null);
  }

  Answer newLine(String account, String offer) {
    return newLine(account, offer, heldNumber(), freeCard());
  }

  Answer line(String account, String offer) {
    Answer line = newLine(account, offer);
    assertThat(line.status()).as(String.valueOf(line.body())).isEqualTo(200);
    return line;
  }

  Answer line() {
    return line(account, field20);
  }

  Answer read(Answer line) {
    return agent(HttpMethod.GET, LINES + "/" + line.id(), null, null);
  }

  Answer asked(String role, Answer line, String command, String body) {
    return call(role, HttpMethod.POST, LINES + "/" + line.id() + "/" + command, line.tag(), body);
  }

  Answer act(String role, Answer line, String command, String body) {
    Answer asked = asked(role, line, command, body);
    if (asked.status() != 202 || BY_ITSELF.contains(command)) {
      return asked;
    }
    settle();
    return read(line);
  }

  Answer act(Answer line, String command, String body) {
    return act("agent", line, command, body);
  }

  Answer planChange(Answer line, String offer, String when) {
    return act(
        line,
        "plan-change",
        "{\"offeringVersionId\":\"%s\",\"when\":\"%s\"}".formatted(offer, when));
  }

  static String state(Answer line) {
    return line.body().get("state").asString();
  }

  static List<String> texts(Answer line, String list, String... fields) {
    return StreamSupport.stream(line.body().get(list).spliterator(), false)
        .map(
            item ->
                List.of(fields).stream()
                    .map(field -> item.path(field).asString("-"))
                    .collect(Collectors.joining(" ")))
        .toList();
  }

  long count(String sql, Object... values) {
    return inside(() -> database.sql(sql).params(values).query(Long.class).single());
  }
}
