package dev.chargeline.commerce;

import static dev.chargeline.commerce.ParentCycleIT.together;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.chargeline.commerce.application.LineKeeper;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.node.ObjectNode;

class SubscriptionIT extends LineTest {

  @Autowired private LineKeeper keeper;

  @Test
  void aNewLineWorksAtOnceAndTellsWhatItHas() {
    Answer line = line();

    assertThat(line.tag()).isEqualTo("\"3\"");
    assertThat(state(line)).isEqualTo("ACTIVE");
    assertThat(line.body().get("number").asString()).isEqualTo("+9995500000");
    assertThat(line.body().get("iccid").asString()).isEqualTo("899990000000000000");
    assertThat(line.body().toString()).doesNotContain("imsi-");
    assertThat(line.body().at("/account/number").asString()).isEqualTo("TT-100001");
    assertThat(line.body().at("/account/nextCycleStart").asString()).isEqualTo("2027-02-01");
    assertThat(line.body().at("/customer/name").asString()).isEqualTo("Mira Thorne");
    assertThat(texts(line, "items", "role", "code", "from", "to"))
        .containsExactly("MAIN LK-POST-20 2027-01-10T09:00:00Z -");
    assertThat(texts(line, "history", "version", "from", "to", "action"))
        .containsExactly(
            "3 PENDING_ACTIVE ACTIVE ACTIVATE",
            "2 CREATED PENDING_ACTIVE ACCEPT",
            "1 - CREATED CREATE");
    assertThat(line.body().get("actions").valueStream().map(Object::toString).toList())
        .containsExactlyInAnyOrder("\"SUSPEND\"", "\"CHANGE_OFFER\"", "\"TERMINATE\"");
    assertThat(read(line).body()).isEqualTo(line.body());
    assertThat(audited("subscription.create")).isEqualTo(1);
  }

  @Test
  void aPlanChangeNowClosesOneItemAtTheInstantTheNextOneOpens() {
    Answer line = line();
    itIs("2027-01-16T09:00:00Z");

    Answer changed = planChange(line, field35, "NOW");

    assertThat(changed.status()).as(String.valueOf(changed.body())).isEqualTo(200);
    assertThat(changed.tag()).isEqualTo("\"4\"");
    assertThat(texts(changed, "items", "code", "from", "to"))
        .containsExactly(
            "LK-POST-20 2027-01-10T09:00:00Z 2027-01-16T09:00:00Z",
            "LK-POST-35 2027-01-16T09:00:00Z -");
    assertThat(read(changed).body()).isEqualTo(changed.body());
  }

  @Test
  void aPlanChangeWaitsForTheLocalMidnightThatEndsThePeriod() {
    Answer line = line();
    itIs("2027-01-16T09:00:00Z");

    Answer planned = planChange(line, field35, "NEXT_CYCLE");

    assertThat(texts(planned, "items", "code", "from", "to"))
        .containsExactly(
            "LK-POST-20 2027-01-10T09:00:00Z 2027-01-31T23:00:00Z",
            "LK-POST-35 2027-01-31T23:00:00Z -");
    Answer second = planChange(planned, field35, "NOW");
    assertThat(second.status()).isEqualTo(409);
    assertThat(second.problem()).isEqualTo("subscription.change-waiting");
  }

  @Test
  void anAddOnEndsWithThePeriod() {
    String extra = offer("LK-ADD-5G", "ADDON", "LK-POST-20");
    Answer line = line();

    Answer added = act(line, "addons", "{\"offeringVersionId\":\"" + extra + "\"}");

    assertThat(texts(added, "items", "role", "code", "to"))
        .containsExactlyInAnyOrder("MAIN LK-POST-20 -", "ADDON LK-ADD-5G 2027-01-31T23:00:00Z");
    assertThat(act(added, "addons", "{\"offeringVersionId\":\"" + field35 + "\"}").faults())
        .containsExactly("offer.wrong-kind /offeringVersionId");
  }

  @Test
  void everyReasonHasItsOwner() {
    Answer line = line();
    String fraud = "{\"reason\":\"FRAUD\"}";
    String asked = "{\"reason\":\"CUSTOMER\"}";
    String dunning = "{\"reason\":\"DUNNING\"}";

    Answer refused = act(line, "suspend", fraud);
    assertThat(refused.status()).isEqualTo(403);
    assertThat(refused.body().get("permission").asString()).isEqualTo("subscription.fraud-suspend");
    assertThat(act("agent-supervisor", line, "suspend", dunning).problem())
        .isEqualTo("subscription.reason-not-yours");
    assertThat(act("agent-supervisor", line, "resume", dunning).status()).isEqualTo(403);

    line = act("agent-supervisor", line, "suspend", fraud);
    line = act(line, "suspend", asked);
    assertThat(texts(line, "history", "action", "reason").subList(0, 2))
        .containsExactly("SUSPEND CUSTOMER", "SUSPEND FRAUD");
    assertThat(act(line, "suspend", asked).problem()).isEqualTo("subscription.reason-set");
    line = act(line, "resume", asked);
    assertThat(state(line)).isEqualTo("SUSPENDED");
    assertThat(act(line, "resume", asked).problem()).isEqualTo("subscription.reason-not-set");
    assertThat(act(line, "resume", fraud).status()).isEqualTo(403);
    line = act("agent-supervisor", line, "resume", fraud);
    assertThat(state(line)).isEqualTo("ACTIVE");
  }

  @Test
  void theLastDayOfServiceIsWhole() {
    Answer line = line();

    Answer ending = act(line, "terminate", "{\"on\":\"2027-01-20\"}");
    assertThat(state(ending)).isEqualTo("PENDING_TERMINATE");
    assertThat(ending.body().get("terminateAt").asString()).isEqualTo("2027-01-20T23:00:00Z");

    Answer kept = act(ending, "terminate/withdraw", null);
    assertThat(state(kept)).isEqualTo("ACTIVE");
    assertThat(kept.body().has("terminateAt")).isFalse();

    assertThat(act(kept, "terminate", "{\"on\":\"2027-01-09\"}").faults())
        .containsExactly("on.past /on");
    assertThat(state(act(kept, "terminate", "{\"on\":\"2027-01-10\"}")))
        .isEqualTo("PENDING_TERMINATE");
  }

  @Test
  void anEndThatHasComeIsNotTakenBack() {
    Answer ending = act(line(), "terminate", "{\"on\":\"2027-01-20\"}");

    itIs("2027-01-20T23:00:00Z");
    Answer refused = act(ending, "terminate/withdraw", null);

    assertThat(refused.status()).isEqualTo(409);
    assertThat(refused.problem()).isEqualTo("subscription.end-reached");
    assertThat(state(read(ending))).isEqualTo("PENDING_TERMINATE");
    itIs("2027-01-20T22:59:59.999Z");
    assertThat(state(act(ending, "terminate/withdraw", null))).isEqualTo("ACTIVE");
  }

  @Test
  void aDayEndsAtLocalMidnightOnBothSidesOfTheClockChange() {
    assertThat(endAfter(line(), "2027-03-27")).isEqualTo("2027-03-27T23:00:00Z");
    assertThat(endAfter(line(), "2027-03-28")).isEqualTo("2027-03-28T22:00:00Z");
    itIs("2027-03-10T09:00:00Z");
    assertThat(texts(planChange(line(), field35, "NEXT_CYCLE"), "items", "from").getLast())
        .isEqualTo("2027-03-31T22:00:00Z");
  }

  private String endAfter(Answer line, String day) {
    return act(line, "terminate", "{\"on\":\"" + day + "\"}").body().get("terminateAt").asString();
  }

  @Test
  void aNewLineAndANewNameOfItsCustomerBothHappen() throws Exception {
    String number = heldNumber();
    ObjectNode wish =
        JSON.createObjectNode()
            .put("offeringVersionId", field20)
            .put("numberId", number)
            .put("simId", freeCard());
    Answer order = lineOrdered(account, wish);
    assertThat(order.status()).as(String.valueOf(order.body())).isEqualTo(202);
    try (ExecutorService people = Executors.newVirtualThreadPerTaskExecutor()) {
      List<Future<Answer>> work =
          inside(
              () -> {
                database
                    .sql("select id from msisdn where id = ?::uuid for update")
                    .param(number)
                    .query(UUID.class)
                    .single();
                Future<Answer> line = people.submit(() -> lineMade(order));
                waiting(1);
                Future<Answer> name =
                    people.submit(() -> changeCustomer(mira, "{\"name\":\"Mira Vale\"}"));
                waiting(2);
                return List.of(line, name);
              });

      assertThat(work.getFirst().get().status()).isEqualTo(200);
      assertThat(work.getLast().get().status()).isEqualTo(200);
    }
  }

  private void waiting(int people) {
    await()
        .atMost(Duration.ofSeconds(30))
        .until(
            () ->
                owner()
                        .queryForObject(
                            "select count(*) from pg_stat_activity"
                                + " where cardinality(pg_blocking_pids(pid)) > 0",
                            Integer.class)
                    == people);
  }

  @Test
  void aTerminatedLineStaysTerminated() {
    Answer ended = act(line(), "terminate", "{}");

    assertThat(ended.status()).as(String.valueOf(ended.body())).isEqualTo(200);
    assertThat(state(ended)).isEqualTo("TERMINATED");
    assertThat(ended.tag()).isEqualTo("\"5\"");
    assertThat(ended.body().get("actions")).isEmpty();
    for (String command : List.of("resume", "suspend")) {
      Answer refused = act(ended, command, "{\"reason\":\"CUSTOMER\"}");
      assertThat(refused.status()).isEqualTo(409);
      assertThat(refused.problem()).isEqualTo("subscription.transition-not-allowed");
      assertThat(refused.body().get("state").asString()).isEqualTo("TERMINATED");
      assertThat(refused.body().get("allowed")).isEmpty();
    }
    assertThat(planChange(ended, field35, "NOW").status()).isEqualTo(409);
  }

  @Test
  void theNumberRestsAndTheCardIsGoneAfterTheEnd() {
    Answer line = line();
    itIs("2027-01-10T10:00:00Z");
    act(line, "terminate", "{}");

    assertThat(
            inside(
                () ->
                    database
                        .sql(
                            "select state || ' ' || (quarantine_until at time zone 'UTC')"
                                + " from msisdn where number = '+9995500000'")
                        .query(String.class)
                        .single()))
        .isEqualTo("QUARANTINE 2027-04-10 10:00:00");
    assertThat(
            count(
                "select count(*) from sim_card"
                    + " where iccid = '899990000000000000' and state = 'RETIRED'"))
        .isEqualTo(1);
  }

  @RepeatedTest(5)
  void ofTwoChangesAtOnceOneIsStale() throws InterruptedException {
    Answer line = line();
    itIs("2027-01-16T09:00:00Z");
    String asked = "{\"reason\":\"CUSTOMER\"}";
    String fraud = "{\"reason\":\"FRAUD\"}";

    assertThat(
            together(
                List.of(
                    () -> act(line, "suspend", asked).status(),
                    () -> act("agent-supervisor", line, "suspend", fraud).status())))
        .containsExactlyInAnyOrder(202, 412);
  }

  @Test
  void theSameChangeTwiceIsStaleTheSecondTime() {
    Answer line = line();
    itIs("2027-01-16T09:00:00Z");

    assertThat(planChange(line, field35, "NOW").status()).isEqualTo(200);
    assertThat(planChange(line, field35, "NOW").status()).isEqualTo(412);
  }

  @Test
  void aChangeSaysWhatWasRead() {
    Answer line = line();

    assertThat(
            agent(
                    HttpMethod.POST,
                    LINES + "/" + line.id() + "/suspend",
                    null,
                    "{\"reason\":\"CUSTOMER\"}")
                .status())
        .isEqualTo(428);
  }

  @Test
  void aLineThatNeedsAnotherOneCannotOutliveIt() {
    stock(5);
    String extraLine = offer("LK-LINE-10", "POSTPAID", "LK-POST-35");

    Answer alone = newLine(account, extraLine);
    assertThat(alone.status()).isEqualTo(422);
    assertThat(alone.faults()).containsExactly("offer.dependency /items/0/offeringVersionId");

    Answer main = line(account, field35);
    Answer second = line(account, extraLine);
    for (Answer refused : List.of(planChange(main, field20, "NOW"), act(main, "terminate", "{}"))) {
      assertThat(refused.status()).isEqualTo(422);
      assertThat(refused.problem()).isEqualTo("offer.dependency");
      assertThat(refused.body().at("/lines/0/id").asString()).isEqualTo(second.id());
      assertThat(refused.body().at("/lines/0/name").asString()).isEqualTo("+9995500002");
    }
    assertThat(state(read(main))).isEqualTo("ACTIVE");
    act(second, "terminate", "{}");
    assertThat(state(act(main, "terminate", "{}"))).isEqualTo("TERMINATED");
  }

  @Test
  void aFixedLineHasAnAccessThatNobodyElseHas() {
    String fibre = offer("LK-BB-250", "BROADBAND");

    Answer line = newLine(account, fixed(fibre));
    assertThat(line.status()).as(String.valueOf(line.body())).isEqualTo(200);
    assertThat(line.body().get("accessRef").asString()).isEqualTo("FTTH-7");
    assertThat(line.body().has("number")).isFalse();
    assertThat(newLine(account, fixed(fibre)).faults())
        .containsExactly("access.not-available /items/0/accessRef");
    act(line, "terminate", "{}");
    assertThat(newLine(account, fixed(fibre)).status()).isEqualTo(200);
  }

  private static ObjectNode fixed(String offer) {
    return JSON.createObjectNode().put("offeringVersionId", offer).put("accessRef", "FTTH-7");
  }

  @Test
  void anOfferThatDoesNotFitIsRefusedWithoutTakingAnything() {
    String prepaid = offer("LK-PRE-10", "PREPAID");
    String number = heldNumber();

    assertThat(newLine(account, prepaid, number, freeCard()).faults())
        .containsExactly("offer.wrong-kind /items/0/offeringVersionId");
    draftsAreEmptied();
    assertThat(newLine(account, UUID.randomUUID().toString(), number, freeCard()).faults())
        .containsExactly("offer.unknown /items/0/offeringVersionId");
    draftsAreEmptied();
    assertThat(newLine(account, field20, number, freeCard()).status()).isEqualTo(200);
  }

  @Test
  void aCustomerSeesAndChangesOnlyItsOwnLines() {
    Answer line = line();
    Answer other = customer(person("Tobias Wren"));
    String own = ownLogin(mira.id());
    String stranger = ownLogin(other.id());
    String path = LINES + "/" + line.id();
    String asked = "{\"reason\":\"CUSTOMER\"}";

    Answer seen = callWith(own, HttpMethod.GET, path, null, null);
    assertThat(seen.status()).isEqualTo(200);
    assertThat(seen.body().toString()).doesNotContain("actor");
    assertThat(callWith(own, HttpMethod.GET, LINES + "?accountId=" + account, null, null).status())
        .isEqualTo(200);
    assertThat(callWith(own, HttpMethod.POST, path + "/suspend", line.tag(), asked).status())
        .isEqualTo(202);
    assertThat(callWith(own, HttpMethod.POST, path + "/terminate", "\"4\"", "{}").status())
        .isEqualTo(403);
    assertThat(
            callWith(own, HttpMethod.POST, path + "/suspend", "\"4\"", "{\"reason\":\"FRAUD\"}")
                .status())
        .isEqualTo(403);

    Answer staff = read(line);
    assertThat(texts(staff, "history", "action", "actor"))
        .startsWith("SUSPEND -", "ACTIVATE test.person");

    assertThat(callWith(stranger, HttpMethod.GET, path, null, null).status()).isEqualTo(404);
    assertThat(callWith(stranger, HttpMethod.POST, path + "/resume", "\"4\"", asked).status())
        .isEqualTo(404);
    assertThat(
            callWith(stranger, HttpMethod.GET, LINES + "?accountId=" + account, null, null)
                .status())
        .isEqualTo(404);
  }

  @Test
  void anotherOperatorHasNoSuchLineAccountOrCard() {
    Answer line = line();
    String number = heldNumber();
    String card = freeCard();
    operator = newOperator();
    Answer theirs = customer(mira());
    String theirAccount = theirs.body().at("/accounts/0/id").asString();
    String theirOffer = offer("LK-POST-20", "POSTPAID");
    stock(1);

    assertThat(read(line).status()).isEqualTo(404);
    assertThat(act(line, "terminate", "{}").status()).isEqualTo(404);
    assertThat(newLine(account, theirOffer, number, card).status()).isEqualTo(404);
    assertThat(newLine(theirAccount, theirOffer, heldNumber(), card).faults())
        .containsExactly("sim.not-available /items/0/simId");
    assertThat(newLine(theirAccount, theirOffer, number, freeCard()).faults())
        .containsExactly("number.not-available /items/0/numberId");
  }

  @Test
  void aListCostsTheSameForOneLineAndForFifty() {
    line();
    int one = trips.during(this::list);
    fiftyMore();
    int fifty = trips.during(this::list);

    assertThat(fifty).as(String.join("\n", trips.seen())).isEqualTo(one).isLessThanOrEqualTo(3);
    assertThat(list().body().get("items")).hasSize(51);
  }

  @Test
  void aLongListComesInPages() {
    line();
    fiftyMore();

    Answer first = agent(HttpMethod.GET, LINES + "?limit=50&accountId=" + account, null, null);
    Answer second =
        agent(
            HttpMethod.GET,
            LINES
                + "?limit=50&accountId="
                + account
                + "&after="
                + first.body().get("next").asString(),
            null,
            null);

    assertThat(first.body().get("items")).hasSize(50);
    assertThat(second.body().get("items")).hasSize(1);
    assertThat(second.body().has("next")).isFalse();
  }

  @Test
  void anOfferKnowsHowManyLinesAreOnIt() {
    line();
    Answer other = line();
    itIs("2027-01-16T09:00:00Z");
    planChange(other, field35, "NEXT_CYCLE");
    Answer third = line();
    itIs("2027-01-16T10:00:00Z");
    act(third, "terminate", "{}");

    assertThat(linesOn(field20)).isEqualTo(2);
    assertThat(linesOn(field35)).isEqualTo(0);
    itIs("2027-02-01T09:00:00Z");
    keeper.work();
    settle();
    assertThat(linesOn(field20)).isEqualTo(1);
    assertThat(linesOn(field35)).isEqualTo(1);
  }

  private int linesOn(String version) {
    return agent(HttpMethod.GET, VERSIONS + version, null, null).body().get("subscribers").asInt();
  }

  private Answer list() {
    return agent(HttpMethod.GET, LINES + "?limit=100&accountId=" + account, null, null);
  }

  private void fiftyMore() {
    owner()
        .update(
            """
            with added as (
              insert into subscription (id, tenant_id, row_version, billing_account_id, customer_id,
                                        state, access_ref, created_at, activated_at)
              select uuidv7(), a.tenant_id, 3, a.id, a.customer_id, 'ACTIVE', 'FTTH-' || n, now(), now()
                from billing_account a cross join generate_series(1, 50) n
               where a.id = ?::uuid
              returning id, tenant_id
            )
            insert into subscription_item (id, tenant_id, subscription_id, offering_version_id, role, from_at)
            select uuidv7(), tenant_id, id, ?::uuid, 'MAIN', now() from added
            """,
            account,
            field20);
  }
}
