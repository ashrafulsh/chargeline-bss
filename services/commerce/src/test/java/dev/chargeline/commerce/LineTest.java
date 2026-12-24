package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.platform.test.LocalServices;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import tools.jackson.databind.node.ObjectNode;

abstract class LineTest extends CustomerTest {

  static final String LINES = "/api/commerce/v1/subscriptions";
  static final String NUMBERS = "/api/commerce/v1/numbers";
  static final String SIMS = "/api/commerce/v1/sims";

  private static final MediaType CSV = MediaType.parseMediaType("text/csv");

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

  Answer newLine(String account, String offer, String number, String card) {
    return agent(
        HttpMethod.POST,
        LINES,
        null,
        JSON.createObjectNode()
            .put("accountId", account)
            .put("offeringVersionId", offer)
            .put("numberId", number)
            .put("simId", card));
  }

  Answer newLine(String account, String offer) {
    return newLine(account, offer, heldNumber(), freeCard());
  }

  Answer line(String account, String offer) {
    Answer line = newLine(account, offer);
    assertThat(line.status()).as(String.valueOf(line.body())).isEqualTo(201);
    return line;
  }

  Answer line() {
    return line(account, field20);
  }

  Answer read(Answer line) {
    return agent(HttpMethod.GET, LINES + "/" + line.id(), null, null);
  }

  Answer act(String role, Answer line, String command, String body) {
    return call(role, HttpMethod.POST, LINES + "/" + line.id() + "/" + command, line.tag(), body);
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
