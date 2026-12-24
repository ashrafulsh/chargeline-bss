package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

abstract class OrderTest extends LineTest {

  static final String ORDERS = "/api/commerce/v1/orders";

  private final Set<String> taken = new HashSet<>();

  static ObjectNode wish(String action) {
    return JSON.createObjectNode().put("action", action);
  }

  static ObjectNode add(String offer, String number, String card) {
    return wish("ADD").put("offeringVersionId", offer).put("numberId", number).put("simId", card);
  }

  static ObjectNode change(String action, Answer line) {
    return wish(action).put("subscriptionId", line.id());
  }

  static ObjectNode planChange(Answer line, String offer) {
    return change("MODIFY", line).put("offeringVersionId", offer);
  }

  static ObjectNode body(ObjectNode... wishes) {
    ObjectNode body = JSON.createObjectNode();
    ArrayNode items = body.putArray("items");
    List.of(wishes).forEach(items::add);
    return body;
  }

  ObjectNode newLineOf(String offer) {
    String card =
        texts(agent(HttpMethod.GET, SIMS + "?state=AVAILABLE&limit=100", null, null), "items", "id")
            .stream()
            .filter(taken::add)
            .findFirst()
            .orElseThrow();
    return add(offer, heldNumber(), card);
  }

  Answer order(HttpMethod method, Answer order, String command, Object body) {
    return agent(method, ORDERS + "/" + order.id() + command, order.tag(), body);
  }

  Answer readOrder(Answer order) {
    return order(HttpMethod.GET, order, "", null);
  }

  Answer draft(String account) {
    Answer draft =
        agent(HttpMethod.POST, ORDERS, null, JSON.createObjectNode().put("accountId", account));
    assertThat(draft.status()).as(String.valueOf(draft.body())).isEqualTo(201);
    return draft;
  }

  Answer items(Answer draft, ObjectNode... wishes) {
    return order(HttpMethod.PUT, draft, "/items", body(wishes));
  }

  Answer preview(Answer draft) {
    return order(HttpMethod.POST, draft, "/preview", null);
  }

  Answer previewed(ObjectNode... wishes) {
    Answer filled = items(draft(account), wishes);
    assertThat(filled.status()).as(String.valueOf(filled.body())).isEqualTo(200);
    Answer priced = preview(filled);
    assertThat(priced.status()).as(String.valueOf(priced.body())).isEqualTo(200);
    return priced;
  }

  Answer submit(Answer draft) {
    return order(HttpMethod.POST, draft, "/submit", null);
  }

  Answer ordered(ObjectNode... wishes) {
    Answer order = submit(previewed(wishes));
    assertThat(order.status()).as(String.valueOf(order.body())).isEqualTo(202);
    return order;
  }

  void owes(String account, String amount) {
    owner()
        .update(
            """
            insert into account_receivable_view
              (tenant_id, billing_account_id, open_amount, overdue_amount, currency, last_event_at)
            values (?, cast(? as uuid), cast(? as numeric), 0, 'EUR', now())
            """,
            operator,
            account,
            amount);
  }

  static List<String> plan(Answer order) {
    List<JsonNode> tasks = order.body().get("tasks").valueStream().toList();
    List<String> ids = tasks.stream().map(task -> task.get("id").asString()).toList();
    return tasks.stream()
        .map(
            task ->
                task.get("kind").asString()
                    + " "
                    + task.get("state").asString()
                    + task.get("dependsOn")
                        .valueStream()
                        .map(before -> " " + ids.indexOf(before.asString()))
                        .collect(Collectors.joining()))
        .toList();
  }

  static String now(Answer order) {
    return order.body().at("/price/now/net").asString()
        + " "
        + order.body().at("/price/now/gross").asString();
  }
}
