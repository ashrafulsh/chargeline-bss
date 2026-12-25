package dev.chargeline.commerce;

import static dev.chargeline.platform.test.TestIdentity.LARKFIELD;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;

import dev.chargeline.platform.test.EventContract;
import dev.chargeline.platform.test.LocalServices;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

class OrderIT extends OrderTest {

  private String extraLine;

  @BeforeEach
  void theDayOfTheExamples() {
    itIs("2027-01-16T10:00:00Z");
    extraLine = offer("LK-LINE-10", "POSTPAID", "LK-POST-35");
  }

  @Test
  void aMainLineWithTwoExtraLinesBecomesAPlanOfFifteenTasks() {
    Answer order = ordered(newLineOf(field35), newLineOf(extraLine), newLineOf(extraLine));

    assertThat(state(order)).isEqualTo("ACKNOWLEDGED");
    assertThat(order.body().get("number").asString()).isEqualTo("TT-O00001");
    assertThat(now(order)).isEqualTo("30.96 37.14");
    assertThat(order.body().at("/price/rows")).hasSize(3);
    assertThat(texts(order, "items", "action", "number", "iccid", "state"))
        .containsExactly(
            "ADD +9995500000 899990000000000000 OPEN",
            "ADD +9995500001 899990000000000001 OPEN",
            "ADD +9995500002 899990000000000002 OPEN");
    assertThat(plan(order))
        .containsExactly(
            "RESERVE_RESOURCES READY",
            "CREATE_SUBSCRIPTION PENDING 0",
            "NETWORK_ACTIVATE PENDING 1",
            "CONFIRM_ACTIVE PENDING 2",
            "NOTIFY PENDING 3",
            "RESERVE_RESOURCES READY",
            "CREATE_SUBSCRIPTION PENDING 5 3",
            "NETWORK_ACTIVATE PENDING 6",
            "CONFIRM_ACTIVE PENDING 7",
            "NOTIFY PENDING 8",
            "RESERVE_RESOURCES READY",
            "CREATE_SUBSCRIPTION PENDING 10 3",
            "NETWORK_ACTIVATE PENDING 11",
            "CONFIRM_ACTIVE PENDING 12",
            "NOTIFY PENDING 13");
    assertThat(readOrder(order).body()).isEqualTo(order.body());
    assertThat(
            count(
                "select count(*) from msisdn where state = 'RESERVED' and reserved_until is null"
                    + " and reserved_by = ?",
                "order:" + order.id()))
        .isEqualTo(3);
    assertThat(audited("order.submit")).isEqualTo(1);
  }

  @Test
  void theEventSaysWhatWasOrdered() {
    Answer order = ordered(newLineOf(field20));

    ConsumerRecord<String, String> event =
        await()
            .atMost(Duration.ofSeconds(60))
            .until(() -> events("commerce.order.v1", operator), found -> !found.isEmpty())
            .getFirst();

    assertThat(event.key()).isEqualTo(order.id());
    JsonNode data = EventContract.dataOf(event.value(), "order.state-changed", 1);
    assertThat(data.get("state").asString()).isEqualTo("ACKNOWLEDGED");
    assertThat(data.get("orderNumber").asString()).isEqualTo("TT-O00001");
    assertThat(data.at("/items/0/offeringVersionId").asString()).isEqualTo(field20);
  }

  @Test
  void aDraftGivesBackWhatItNoLongerHas() {
    String number = heldNumber();
    String card = freeCard();
    Answer draft = items(draft(account), add(field20, number, card));
    assertThat(heldBy(draft)).isEqualTo(2);

    draft = items(draft, newLineOf(field20));
    assertThat(heldBy(draft)).isEqualTo(2);
    assertThat(count("select count(*) from msisdn where state = 'RESERVED'")).isEqualTo(1);

    draft = items(draft);
    assertThat(draft.status()).isEqualTo(200);
    assertThat(count("select count(*) from msisdn where state = 'AVAILABLE'")).isEqualTo(5);
    assertThat(count("select count(*) from sim_card where state = 'AVAILABLE'")).isEqualTo(5);
  }

  @Test
  void oneNumberCannotBeInTwoOrders() {
    ObjectNode first = newLineOf(field20);
    items(draft(account), first);
    Answer refused = items(draft(account), first);

    assertThat(refused.status()).isEqualTo(422);
    assertThat(refused.problem()).isEqualTo("order.items-invalid");
    assertThat(refused.faults())
        .containsExactly(
            "number.not-available /items/0/numberId", "sim.not-available /items/0/simId");
    assertThat(items(draft(account), newLineOf(field20), first).faults())
        .contains("number.not-available /items/1/numberId");
  }

  @Test
  void itemsThatMakeNoSenseAreRefusedWithTheirPlace() {
    Answer draft = draft(account);
    ObjectNode line = newLineOf(field20);

    assertThat(
            items(
                    draft,
                    line,
                    line,
                    wish("DELETE"),
                    wish("ADD").put("when", "NEXT_CYCLE").put("on", "2027-02-01"),
                    wish("ADD").put("offeringVersionId", UUID.randomUUID().toString()),
                    wish("NO_CHANGE")
                        .put("subscriptionId", UUID.randomUUID().toString())
                        .put("offeringVersionId", field20)
                        .put("simId", UUID.randomUUID().toString())
                        .put("numberId", UUID.randomUUID().toString())
                        .put("accessRef", "DOCK-1"))
                .faults())
        .containsExactly(
            "number.twice /items/1/numberId",
            "sim.twice /items/1/simId",
            "line.missing /items/2/subscriptionId",
            "when.not-possible /items/3/when",
            "on.not-possible /items/3/on",
            "offer.not-needed /items/5/offeringVersionId",
            "number.not-needed /items/5/numberId",
            "sim.not-needed /items/5/simId",
            "access.not-needed /items/5/accessRef");
    assertThat(
            items(
                    draft,
                    wish("ADD").put("offeringVersionId", UUID.randomUUID().toString()),
                    wish("DELETE").put("subscriptionId", UUID.randomUUID().toString()))
                .faults())
        .containsExactly(
            "offer.unknown /items/0/offeringVersionId", "line.unknown /items/1/subscriptionId");
    assertThat(
            items(
                    draft,
                    IntStream.range(0, 51).mapToObj(n -> wish("ADD")).toArray(ObjectNode[]::new))
                .status())
        .isEqualTo(400);
    assertThat(items(draft, wish("SET_STATE")).status()).isEqualTo(400);
    assertThat(
            items(
                    draft,
                    wish("ADD").put("offeringVersionId", field20).put("accessRef", "D".repeat(41)),
                    wish("DELETE")
                        .put("subscriptionId", UUID.randomUUID().toString())
                        .put("on", "+999999999-01-01"))
                .faults())
        .containsExactly("access.invalid /items/0/accessRef", "on.invalid /items/1/on");
    assertThat(readOrder(draft).tag()).isEqualTo(draft.tag());
  }

  @Test
  void aPriceFromTheBrowserIsIgnored() {
    ObjectNode body = body(newLineOf(field20).put("monthlyPrice", "0.01"));
    body.set("price", JSON.readTree("{\"now\":{\"net\":\"0.01\",\"gross\":\"0.01\"}}"));
    Answer filled = order(HttpMethod.PUT, draft(account), "/items", body);

    assertThat(filled.status()).isEqualTo(200);
    assertThat(now(preview(filled))).isEqualTo("10.32 12.38");
  }

  @Test
  void aPriceThatIsNotTheOneShownStopsTheOrder() {
    Answer draft = previewed(newLineOf(field20));
    itIs("2027-01-17T10:00:00Z");
    owner()
        .update(
            "update msisdn set reserved_until = '2027-01-18' where tenant_id = ? and state = 'RESERVED'",
            operator);
    owner()
        .update(
            "update sim_card set reserved_until = '2027-01-18' where tenant_id = ? and state = 'RESERVED'",
            operator);

    Answer refused = submit(draft);

    assertThat(refused.status()).isEqualTo(409);
    assertThat(refused.problem()).isEqualTo("order.price-changed");
    assertThat(refused.body().at("/shown/now/net").asString()).isEqualTo("10.32");
    assertThat(refused.body().at("/current/now/net").asString()).isEqualTo("9.68");
    assertThat(submit(preview(draft)).status()).isEqualTo(202);
  }

  @Test
  void aShortPeriodKeepsItsDaysWhenTheAccountIsChanged() {
    changeAccount(account(account), "{\"cycleDay\":20}");
    itIs("2027-02-05T10:00:00Z");
    assertThat(now(previewed(newLineOf(field20)))).isEqualTo("15.79 18.95");

    changeAccount(account(account), "{\"paymentTermsDays\":30}");
    assertThat(now(previewed(newLineOf(field20)))).isEqualTo("15.79 18.95");

    changeAccount(account(account), "{\"cycleDay\":10}");
    assertThat(now(previewed(newLineOf(field20)))).isEqualTo("15.79 18.95");
  }

  @Test
  void aSentOrderSaysTheDayItReallyStarts() {
    itIs("2027-01-31T22:50:00Z");
    Answer draft = previewed(planChange(line(), field35).put("when", "NEXT_CYCLE"));
    assertThat(draft.body().at("/price/rows/0/from").asString()).isEqualTo("2027-02-01");
    itIs("2027-01-31T23:10:00Z");

    Answer sent = submit(draft);

    assertThat(sent.status()).isEqualTo(202);
    assertThat(sent.body().at("/price/rows/0/from").asString()).isEqualTo("2027-03-01");
  }

  @Test
  void anEndBeforeTheRunningPeriodHasAPriceAndIsRefused() {
    Answer draft = previewed(change("DELETE", line()).put("on", "2026-12-15"));

    assertThat(now(draft)).isEqualTo("-10.32 -12.38");
    assertThat(submit(draft).faults()).containsExactly("on.past /items/0/on");
  }

  @Test
  void aPartnerSeesAndMakesNoOrderHere() {
    Answer draft = previewed(newLineOf(field20));
    String order = ORDERS + "/" + draft.id();

    assertThat(
            List.of(
                call("partner-api", HttpMethod.GET, ORDERS, null, null),
                call("partner-api", HttpMethod.GET, order, null, null),
                call(
                    "partner-api",
                    HttpMethod.POST,
                    ORDERS,
                    null,
                    JSON.createObjectNode().put("accountId", account)),
                call("partner-api", HttpMethod.PUT, order + "/items", draft.tag(), body()),
                call("partner-api", HttpMethod.POST, order + "/preview", null, null),
                call("partner-api", HttpMethod.POST, order + "/submit", draft.tag(), null)))
        .extracting(Answer::status, Answer::problem)
        .containsOnly(tuple(403, "access.denied"));
    assertThat(readOrder(draft).body()).isEqualTo(draft.body());
  }

  @Test
  void whatWasNotShownIsNotOrdered() {
    Answer draft = items(draft(account), newLineOf(field20));
    assertThat(submit(draft).problem()).isEqualTo("order.price-not-shown");

    Answer priced = preview(draft);
    items(priced, newLineOf(field35));
    Answer refused = submit(priced);

    assertThat(refused.status()).isEqualTo(412);
    assertThat(submit(readOrder(draft)).problem()).isEqualTo("order.price-not-shown");
  }

  @Test
  void aHoldThatEndedOffersThreeOtherNumbers() {
    Answer draft = previewed(newLineOf(field20));
    itIs("2027-01-16T10:30:00Z");

    Answer refused = submit(draft);

    assertThat(refused.status()).isEqualTo(422);
    assertThat(refused.problem()).isEqualTo("order.not-possible");
    assertThat(refused.faults())
        .containsExactly(
            "number.reservation-expired /items/0/numberId",
            "sim.reservation-expired /items/0/simId");
    assertThat(refused.body().get("numbers").valueStream().map(n -> n.get("number").asString()))
        .containsExactly("+9995500001", "+9995500002", "+9995500003");
  }

  @Test
  void anOfferThatIsRetiredAfterThePreviewIsNotSold() {
    Answer draft = previewed(newLineOf(field20));
    call("catalog-manager", HttpMethod.POST, VERSIONS + field20 + "/retire", null, null);

    assertThat(submit(draft).faults())
        .containsExactly("offer.not-sellable /items/0/offeringVersionId");
    assertThat(state(readOrder(draft))).isEqualTo("DRAFT");
  }

  @Test
  void anOrderThatWasSentIsNoDraftAnyMore() {
    Answer order = ordered(newLineOf(field20));

    assertThat(items(order).problem()).isEqualTo("order.not-a-draft");
    assertThat(preview(order).problem()).isEqualTo("order.not-a-draft");
    assertThat(submit(order).problem()).isEqualTo("order.not-a-draft");
    assertThat(
            supervisor(
                    HttpMethod.POST,
                    ORDERS + "/" + order.id() + "/release",
                    order.tag(),
                    "{\"reason\":\"Pays by card\"}")
                .problem())
        .isEqualTo("order.not-held");
  }

  @Test
  void aClosedAccountGetsNoOrder() {
    changeAccount(
        changeAccount(account(account), "{\"state\":\"FINAL_BILLING\"}"), "{\"state\":\"CLOSED\"}");

    Answer refused =
        agent(HttpMethod.POST, ORDERS, null, JSON.createObjectNode().put("accountId", account));

    assertThat(refused.status()).isEqualTo(409);
    assertThat(refused.problem()).isEqualTo("account.closed");
  }

  @Test
  void twoOrdersCannotWorkOnOneLine() {
    Answer line = line();
    Answer first = ordered(planChange(line, field35));

    Answer refused = submit(previewed(change("DELETE", line)));

    assertThat(refused.status()).isEqualTo(409);
    assertThat(refused.problem()).isEqualTo("order.line-busy");
    assertThat(refused.body().get("orderId").asString()).isEqualTo(first.id());
  }

  @Test
  void oneAccessIsOrderedOnce() {
    String fibre = offer("LK-BB-250", "BROADBAND");
    ordered(wish("ADD").put("offeringVersionId", fibre).put("accessRef", "DOCK-1"));

    assertThat(
            submit(
                    previewed(
                        wish("ADD").put("offeringVersionId", fibre).put("accessRef", "DOCK-1")))
                .faults())
        .containsExactly("access.not-available /items/0/accessRef");
  }

  @Test
  void aLineOfAnotherAccountIsUnknown() {
    Answer line = line();
    Answer other = open(mira.id(), prepaid());

    assertThat(items(draft(other.id()), change("DELETE", line)).faults())
        .containsExactly("line.unknown /items/0/subscriptionId");
  }

  @Test
  void anotherOperatorAndAnotherCustomerSeeNothing() {
    Answer order = ordered(newLineOf(field20));
    String path = ORDERS + "/" + order.id();
    String stranger = LocalServices.identity().staff(LARKFIELD, "agent-supervisor");
    String other = ownLogin(UUID.randomUUID().toString());
    String own = ownLogin(mira.id());

    for (String token : List.of(stranger, other)) {
      assertThat(callWith(token, HttpMethod.GET, path, null, null).status()).isEqualTo(404);
      assertThat(callWith(token, HttpMethod.POST, path + "/submit", order.tag(), null).status())
          .isEqualTo(404);
      assertThat(
              callWith(
                      token,
                      HttpMethod.POST,
                      ORDERS,
                      null,
                      JSON.createObjectNode().put("accountId", account))
                  .status())
          .isEqualTo(404);
      assertThat(callWith(token, HttpMethod.GET, ORDERS, null, null).body().get("items")).isEmpty();
    }
    assertThat(callWith(own, HttpMethod.GET, path, null, null).status()).isEqualTo(200);
    assertThat(callWith(own, HttpMethod.GET, ORDERS, null, null).body().get("items")).hasSize(1);
    assertThat(
            callWith(own, HttpMethod.POST, path + "/release", order.tag(), "{\"reason\":\"Mine\"}")
                .status())
        .isEqualTo(403);
    assertThat(call("auditor", HttpMethod.GET, path, null, null).status()).isEqualTo(200);
    assertThat(call("auditor", HttpMethod.POST, path + "/submit", order.tag(), null).status())
        .isEqualTo(403);
  }

  @Test
  void theListIsNewestFirstAndNeedsAsManyTripsForFiftyAsForOne() {
    Answer first = ordered(newLineOf(field20));
    itIs("2027-01-16T10:00:01Z");
    Answer draft = draft(account);
    Answer list = agent(HttpMethod.GET, ORDERS, null, null);
    assertThat(texts(list, "items", "id", "number", "state", "customer", "size", "monthly"))
        .containsExactly(
            draft.id() + " - DRAFT Mira Thorne 0 -",
            first.id() + " TT-O00001 ACKNOWLEDGED Mira Thorne 1 24.00");
    assertThat(texts(agent(HttpMethod.GET, ORDERS + "?state=DRAFT", null, null), "items", "id"))
        .containsExactly(draft.id());

    int one = trips.during(() -> agent(HttpMethod.GET, ORDERS + "?limit=1", null, null));
    IntStream.range(0, 50).forEach(place -> draft(account));
    int fifty = trips.during(() -> agent(HttpMethod.GET, ORDERS + "?limit=50", null, null));
    assertThat(fifty).isEqualTo(one).isLessThanOrEqualTo(3);

    Answer page = agent(HttpMethod.GET, ORDERS + "?limit=50", null, null);
    Answer next =
        agent(
            HttpMethod.GET,
            ORDERS + "?limit=50&after=" + page.body().get("next").asString(),
            null,
            null);
    assertThat(next.body().get("items")).hasSize(2);
    assertThat(next.body().has("next")).isFalse();
  }

  @Test
  void anItemListMayBeSentAgainAndAgain() {
    Answer draft = draft(account);
    ObjectNode line = newLineOf(field20);
    draft = items(draft, line);
    itIs("2027-01-16T10:20:00Z");
    draft = items(draft, line);
    itIs("2027-01-16T10:40:00Z");

    assertThat(submit(preview(draft)).status()).isEqualTo(202);
    assertThat(Map.of("orders", count("select count(*) from product_order")))
        .containsEntry("orders", 1L);
  }

  private long heldBy(Answer order) {
    String holder = "order:" + order.id();
    return count("select count(*) from msisdn where reserved_by = ?", holder)
        + count("select count(*) from sim_card where reserved_by = ?", holder);
  }
}
