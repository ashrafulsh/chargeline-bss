package dev.chargeline.commerce;

import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.node.ObjectNode;

abstract class FulfilmentCase extends OrderTest {

  TestNetwork network;

  @BeforeEach
  void aHundredNumbers() {
    network = TestNetwork.of(operator);
    importing(NUMBERS, numbers(100));
    importing(SIMS, cards(20));
  }

  @Override
  String speedOf(String code) {
    return code.equals("LK-POST-35") ? "MB-100" : super.speedOf(code);
  }

  ObjectNode newLineOf(String offer, String number) {
    Answer held = reserve("{\"number\":\"" + number + "\"}");
    return newLineOf(offer).put("numberId", held.body().at("/numbers/0/id").asString());
  }

  Answer lineOf(Answer order) {
    String id =
        inside(
            () ->
                database
                    .sql(
                        "select subscription_id::text from product_order_item"
                            + " where order_id = ?::uuid and subscription_id is not null"
                            + " order by line_no limit 1")
                    .param(order.id())
                    .query(String.class)
                    .single());
    return agent(HttpMethod.GET, LINES + "/" + id, null, null);
  }

  List<String> rows(String sql) {
    return inside(() -> database.sql(sql).query(String.class).list());
  }

  static String endingOn(int ending) {
    return "+99955%05d".formatted(ending);
  }

  String numberIs(String number) {
    return rows("select state from msisdn where number = '" + number + "'").getFirst();
  }
}
