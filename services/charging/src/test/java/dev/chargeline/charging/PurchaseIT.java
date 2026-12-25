package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class PurchaseIT extends ApiTest {

  private UUID account;
  private UUID line;
  private UUID extra;
  private final UUID item = UUID.randomUUID();

  @BeforeEach
  void aPrepaidLine() {
    itIs(SIXTEENTH);
    account = account("PREPAID");
    line = line(account, main(plan("10.00", 100), "2027-06-01T00:00:00Z"));
    extra = addOn("4.99", 5120);
  }

  @Test
  void threeEqualCallsTakeTheMoneyOnce() {
    topUp(account, "10.00");

    List<Answer> answers =
        atTheSameTime(
            List.of(
                () -> untilItIsFree(() -> purchase(item, account, line, extra)),
                () -> untilItIsFree(() -> purchase(item, account, line, extra)),
                () -> untilItIsFree(() -> purchase(item, account, line, extra))));

    assertThat(answers).extracting(Answer::status).containsOnly(201);
    assertThat(answers).extracting(answer -> answer.text("chargeId")).hasSize(3);
    assertThat(answers.stream().map(answer -> answer.text("chargeId")).distinct()).hasSize(1);
    assertThat(wallet(account)).isEqualByComparingTo("4.01");
    JsonNode charge = sent("charge.recorded").getFirst();
    assertThat(sent("charge.recorded")).hasSize(1);
    assertThat(charge.get("source").asString()).isEqualTo("PURCHASE");
    assertThat(charge.get("sourceRef").asString()).isEqualTo(item.toString());
    assertThat(new BigDecimal(charge.get("net").asString())).isEqualByComparingTo("4.99");
    assertThat(new BigDecimal(charge.get("gross").asString())).isEqualByComparingTo("5.99");
    assertThat(charge.get("periodStart").asString()).isEqualTo("2027-01-01");
    everythingAddsUp();
  }

  @Test
  void aWalletWithLessIsRefusedAndKeepsItsMoney() {
    topUp(account, "5.00");

    Answer refused = purchase(item, account, line, extra);

    assertThat(refused.status()).isEqualTo(409);
    assertThat(refused.problem()).isEqualTo("wallet.insufficient");
    assertThat(wallet(account)).isEqualByComparingTo("5.00");
    assertThat(sent("charge.recorded")).isEmpty();

    topUp(account, "0.99");
    assertThat(purchase(item, account, line, extra).status()).isEqualTo(201);
    assertThat(wallet(account)).isEqualByComparingTo("0");
  }

  @Test
  void aRollBackGivesTheMoneyBackOnce() {
    topUp(account, "10.00");
    purchase(item, account, line, extra);

    for (int call = 0; call < 3; call++) {
      Answer cancelled = cancel(item, account, line);
      assertThat(cancelled.status()).isEqualTo(200);
      assertThat(cancelled.text("state")).isEqualTo("CANCELLED");
    }

    assertThat(wallet(account)).isEqualByComparingTo("10.00");
    assertThat(sent("charge.reversed")).hasSize(1);
    Answer late = purchase(item, account, line, extra);
    assertThat(late.status()).isEqualTo(409);
    assertThat(late.problem()).isEqualTo("purchase.cancelled");
    assertThat(wallet(account)).isEqualByComparingTo("10.00");
    everythingAddsUp();
  }

  @Test
  void aCancelThatOvertakesItsPurchaseStopsIt() {
    topUp(account, "10.00");

    assertThat(cancel(item, account, line).status()).isEqualTo(200);
    Answer late = purchase(item, account, line, extra);

    assertThat(late.status()).isEqualTo(409);
    assertThat(late.problem()).isEqualTo("purchase.cancelled");
    assertThat(cancel(item, account, line).status()).isEqualTo(200);
    assertThat(wallet(account)).isEqualByComparingTo("10.00");
    assertThat(sent("charge.recorded")).isEmpty();
  }

  @Test
  void aPurchaseAndItsCancelAtTheSameTimeNeverLoseMoney() {
    topUp(account, "10.00");

    for (int round = 0; round < 10; round++) {
      UUID one = UUID.randomUUID();
      atTheSameTime(
          List.of(
              () -> untilItIsFree(() -> purchase(one, account, line, extra)),
              () -> untilItIsFree(() -> cancel(one, account, line))));
      assertThat(wallet(account)).isEqualByComparingTo("10.00");
    }
    everythingAddsUp();
  }

  @Test
  void whatHasNotArrivedYetIsTriedAgainLater() {
    UUID nobody = UUID.randomUUID();

    assertThat(purchase(item, nobody, line, extra).status()).isEqualTo(503);
    assertThat(purchase(item, account, line, UUID.randomUUID()).status()).isEqualTo(503);
    assertThat(cancel(item, nobody, line).status()).isEqualTo(200);
    assertThat(cancel(item, nobody, line).status()).isEqualTo(200);
  }

  @Test
  void aNewLineMayPayBeforeItIsKnownHere() {
    topUp(account, "10.00");

    assertThat(purchase(item, account, UUID.randomUUID(), extra).status()).isEqualTo(201);

    assertThat(wallet(account)).isEqualByComparingTo("4.01");
  }

  @Test
  void onlyAWalletAndAOneTimePriceMakeAPurchase() {
    UUID postpaid = account("POSTPAID");
    UUID other = account("PREPAID");
    topUp(other, "10.00");
    topUp(account, "50.00");

    assertThat(purchase(item, postpaid, UUID.randomUUID(), extra).problem())
        .isEqualTo("purchase.not-possible");
    assertThat(purchase(item, account, line, plan("10.00", 100)).problem())
        .isEqualTo("purchase.not-possible");
    assertThat(purchase(item, other, line, extra).problem()).isEqualTo("purchase.not-possible");
    assertThat(wallet(other)).isEqualByComparingTo("10.00");
    assertThat(wallet(account)).isEqualByComparingTo("50.00");
  }

  @Test
  void aPurchaseIsGivenBackToItsOwnAccountOnly() {
    UUID other = account("PREPAID");
    topUp(account, "10.00");
    purchase(item, account, line, extra);

    assertThat(cancel(item, other, line).status()).isEqualTo(409);

    assertThat(wallet(account)).isEqualByComparingTo("4.01");
    assertThat(wallet(other)).isEqualByComparingTo("0");
    assertThat(cancel(item, account, line).status()).isEqualTo(200);
    assertThat(wallet(account)).isEqualByComparingTo("10.00");
  }

  @Test
  void moneyThatComesBackPaysAPeriodThatWaited() {
    topUp(account, "12.00");
    UUID plan = plan("10.00", 3072);
    purchase(item, account, line, extra);
    lineIs(account, line, "ACTIVE", main(plan, JANUARY));
    itIs(FEBRUARY);
    renew();
    assertThat(allowances(account)).isEmpty();
    assertThat(sent("period.renewal-failed")).isNotEmpty();

    cancel(item, account, line);

    assertThat(wallet(account)).isEqualByComparingTo("0");
    assertThat(allowances(account)).hasSize(1);
  }

  @Test
  void onlyTheOrderingServiceBuys() {
    var body =
        Map.of(
            "orderItemId",
            item,
            "accountId",
            account,
            "subscriptionId",
            line,
            "offeringVersionId",
            extra);
    for (String token :
        List.of(service("svc-billing"), person("nadia.agent", "agent"), service("agent"))) {
      assertThat(post(token, "/internal/" + operator + "/purchases", body).problem())
          .isEqualTo("service.not-allowed");
      assertThat(
              post(
                      token,
                      "/internal/" + operator + "/purchases/" + item + "/cancel",
                      Map.of("accountId", account, "subscriptionId", line))
                  .problem())
          .isEqualTo("service.not-allowed");
    }
  }

  @Test
  void everyValueOfAPurchaseIsNeeded() {
    Map<String, Object> whole =
        Map.of(
            "orderItemId",
            item,
            "accountId",
            account,
            "subscriptionId",
            line,
            "offeringVersionId",
            extra);
    for (String missing : whole.keySet()) {
      Map<String, Object> body = new HashMap<>(whole);
      body.put(missing, null);
      Answer refused = post(service("svc-commerce"), "/internal/" + operator + "/purchases", body);
      assertThat(refused.status()).as(missing).isEqualTo(400);
      assertThat(refused.problem()).as(missing).isEqualTo("value-missing");
    }
  }

  @Test
  void anotherOperatorHasItsOwnKeys() {
    topUp(account, "10.00");
    purchase(item, account, line, extra);
    UUID first = operator;
    aNewOperator();

    assertThat(purchase(item, account, line, extra).status()).isEqualTo(503);
    assertThat(cancel(item, account, line).status()).isEqualTo(200);

    operator = first;
    assertThat(wallet(account)).isEqualByComparingTo("4.01");
  }

  private static Answer untilItIsFree(java.util.function.Supplier<Answer> call) {
    Answer answer = call.get();
    while (answer.status() == 409 && answer.problem().equals("changing-now")) {
      answer = call.get();
    }
    return answer;
  }
}
