package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class FourEyesIT extends ApiTest {

  private static final String CHANGES = API + "/balance-changes";

  private UUID account;
  private String nadia;
  private String otto;

  @BeforeEach
  void aWalletWithFiveEuros() {
    itIs(SIXTEENTH);
    account = account("PREPAID");
    topUp(account, "5.00");
    nadia = person("nadia.agent", "agent");
    otto = person("otto.supervisor", "agent-supervisor");
  }

  @Test
  void twoPeopleChangeAWallet() {
    Answer asked = ask(nadia, "WALLET", "1.00");

    assertThat(asked.status()).isEqualTo(202);
    assertThat(asked.text("state")).isEqualTo("PENDING");
    assertThat(asked.text("requestedBy")).isEqualTo("nadia.agent");
    assertThat(asked.text("customerId"))
        .isEqualTo(new UUID(account.getMostSignificantBits(), 0).toString());
    assertThat(wallet(account)).isEqualByComparingTo("5.00");
    assertThat(freeOnTheScreen()).isEqualTo("5.000000");
    assertThat(get(otto, CHANGES + "?state=PENDING").body().get("items")).hasSize(1);

    Answer approved = approve(otto, asked);

    assertThat(approved.status()).isEqualTo(200);
    assertThat(approved.text("state")).isEqualTo("APPROVED");
    assertThat(approved.text("decidedBy")).isEqualTo("otto.supervisor");
    assertThat(freeOnTheScreen()).isEqualTo("6.000000");
    assertThat(wallet(account)).isEqualByComparingTo("6.00");
    assertThat(entries("MANUAL")).containsExactly("1.000000 REQUEST " + asked.text("id"));
    JsonNode told = sent("wallet.changed").getLast();
    assertThat(told.get("kind").asString()).isEqualTo("MANUAL");
    assertThat(told.get("sourceId").asString()).isEqualTo(asked.text("id"));
    assertThat(told.get("amount").asString()).isEqualTo("1.000000");
    assertThat(trail())
        .containsExactly(
            "balance-change.request nadia.agent", "balance-change.approve otto.supervisor");
    assertThat(get(otto, CHANGES + "?state=PENDING").body().get("items")).isEmpty();
    everythingAddsUp();
  }

  @Test
  void nobodyApprovesTheirOwnRequest() {
    Answer asked = ask(otto, "WALLET", "1.00");

    assertThat(approve(otto, asked).problem()).isEqualTo("four-eyes");
    assertThat(post(otto, CHANGES + "/" + asked.text("id") + "/reject", null).problem())
        .isEqualTo("four-eyes");
    assertThat(wallet(account)).isEqualByComparingTo("5.00");
    assertThatThrownBy(
            () ->
                owner()
                    .update(
                        "update balance_change_request set state = 'APPROVED', decided_at = now(),"
                            + " decided_by = requested_by where id = ?::uuid",
                        asked.text("id")))
        .hasStackTraceContaining("balance_change_four_eyes");
    assertThat(approve(nadia, asked).status()).isEqualTo(403);
    assertThat(approve(person("greta.finance", "finance-controller"), asked).status())
        .isEqualTo(200);
  }

  @Test
  void aDecisionIsMadeOnce() {
    Answer asked = ask(nadia, "WALLET", "1.00");
    String greta = person("greta.finance", "finance-controller");

    List<Integer> answers =
        atTheSameTime(
            List.of(
                () -> approve(otto, asked).status(),
                () -> approve(greta, asked).status(),
                () -> approve(otto, asked).status()));

    assertThat(answers).containsOnly(200, 409).containsOnlyOnce(200);
    assertThat(wallet(account)).isEqualByComparingTo("6.00");
    assertThat(post(greta, CHANGES + "/" + asked.text("id") + "/reject", null).problem())
        .isEqualTo("balance-change.decided");
    assertThat(wallet(account)).isEqualByComparingTo("6.00");
  }

  @Test
  void aRejectedRequestMovesNothing() {
    Answer asked = ask(nadia, "WALLET", "1.00");

    Answer rejected = post(otto, CHANGES + "/" + asked.text("id") + "/reject", null);

    assertThat(rejected.status()).isEqualTo(200);
    assertThat(rejected.text("state")).isEqualTo("REJECTED");
    assertThat(approve(otto, asked).problem()).isEqualTo("balance-change.decided");
    assertThat(wallet(account)).isEqualByComparingTo("5.00");
    assertThat(trail()).last().isEqualTo("balance-change.reject otto.supervisor");
  }

  @Test
  void aWalletNeverGoesBelowZero() {
    assertThat(ask(nadia, "WALLET", "-5.01").problem()).isEqualTo("balance.too-low");
    Answer asked = ask(nadia, "WALLET", "-5.00");
    UUID item = UUID.randomUUID();
    assertThat(purchase(item, account, UUID.randomUUID(), addOn("1.00", 1)).status())
        .isEqualTo(201);

    assertThat(approve(otto, asked).problem()).isEqualTo("balance.too-low");

    assertThat(wallet(account)).isEqualByComparingTo("3.80");
    cancel(item, account, UUID.randomUUID());
    assertThat(approve(otto, asked).status()).isEqualTo(200);
    assertThat(wallet(account)).isEqualByComparingTo("0");
  }

  @Test
  void onlyWhatFitsTheBucketIsAccepted() {
    for (String amount : List.of("0", "-0.00", "1.001", "1000000000", "-1000000000")) {
      Answer refused = ask(nadia, "WALLET", amount);
      assertThat(refused.status()).as(amount).isEqualTo(422);
      assertThat(refused.problem()).isEqualTo("amount-invalid");
    }
    for (String amount : List.of("1e309", "NaN", "", " 1", "1,00", "1234567890123456")) {
      Answer refused = ask(nadia, "WALLET", amount);
      assertThat(refused.status()).as(amount).isEqualTo(400);
      assertThat(refused.problem()).isEqualTo("amount-invalid");
    }
    Map<String, Object> blank = new HashMap<>(wish("WALLET", "1.00"));
    blank.put("note", null);
    assertThat(post(nadia, asking(account), blank).problem()).isEqualTo("note-invalid");
    blank.put("note", "  ");
    assertThat(post(nadia, asking(account), blank).problem()).isEqualTo("note-invalid");
    blank.put("note", "x".repeat(501));
    assertThat(post(nadia, asking(account), blank).problem()).isEqualTo("note-invalid");
  }

  @Test
  void whatIsMissingIsNamedAndNotGuessed() {
    for (String missing : List.of("bucketId", "amount", "reasonCode")) {
      Map<String, Object> body = new HashMap<>(wish("WALLET", "1.00"));
      body.put(missing, null);
      Answer refused = post(nadia, asking(account), body);
      assertThat(refused.status()).as(missing).isEqualTo(400);
      assertThat(refused.problem()).as(missing).isEqualTo("value-missing");
    }
  }

  @Test
  void anAllowanceGrowsByWholeUnitsAndALimitNotAtAll() {
    UUID postpaid = account("POSTPAID");
    line(postpaid, main(plan("20.00", 100), JANUARY));
    account = postpaid;

    assertThat(ask(nadia, "CREDIT", "10.00").problem()).isEqualTo("bucket.not-changeable");
    assertThat(ask(nadia, "ALLOWANCE", "0.5").problem()).isEqualTo("amount-invalid");
    Answer asked = ask(nadia, "ALLOWANCE", String.valueOf(50 * MIB));
    assertThat(approve(otto, asked).status()).isEqualTo(200);

    assertThat(asked.text("offer")).isEqualTo("Plan of 20.00");
    assertThat(asked.text("line")).startsWith("+999");
    assertThat(allowances(postpaid).getFirst()).startsWith("150 MiB");
    assertThat(sent("wallet.changed")).hasSize(1);
    everythingAddsUp();
  }

  @Test
  void aBucketThatEndedWhileTheRequestWaitedIsLeftAlone() {
    UUID postpaid = account("POSTPAID");
    line(postpaid, main(plan("20.00", 100), JANUARY));
    account = postpaid;
    Answer asked = ask(nadia, "ALLOWANCE", String.valueOf(MIB));

    itIs(FEBRUARY);

    assertThat(approve(otto, asked).problem()).isEqualTo("bucket.ended");
    assertThat(post(otto, CHANGES + "/" + asked.text("id") + "/reject", null).status())
        .isEqualTo(200);
  }

  @Test
  void aBucketBelongsToTheAccountOfTheRequest() {
    UUID other = account("PREPAID");
    var wish = wish("WALLET", "1.00");

    assertThat(post(nadia, asking(other), wish).problem()).isEqualTo("bucket.unknown");
    assertThat(post(nadia, asking(UUID.randomUUID()), wish).problem()).isEqualTo("account.unknown");
    aNewOperator();
    assertThat(post(person("sam.agent", "agent"), asking(other), wish).problem())
        .isEqualTo("account.unknown");
  }

  @Test
  void moneyByHandPaysAPeriodThatWaited() {
    line(account, main(plan("10.00", 3072), JANUARY));
    itIs(FEBRUARY);
    renew();
    assertThat(allowances(account)).isEmpty();

    approve(otto, ask(nadia, "WALLET", "7.00"));

    assertThat(allowances(account)).hasSize(1);
    assertThat(wallet(account)).isEqualByComparingTo("0");
  }

  private String freeOnTheScreen() {
    return get(otto, API + "/accounts/" + account + "/balances")
        .body()
        .at("/buckets/0/free")
        .asString();
  }

  private Answer ask(String token, String kind, String amount) {
    return post(token, asking(account), wish(kind, amount));
  }

  private static String asking(UUID account) {
    return API + "/accounts/" + account + "/balance-changes";
  }

  private Map<String, Object> wish(String kind, String amount) {
    UUID bucket =
        owner()
            .queryForObject(
                "select id from bucket where account_id = ? and kind = ? order by valid_to limit 1",
                UUID.class,
                account,
                kind);
    return Map.of(
        "bucketId",
        bucket,
        "amount",
        amount,
        "reasonCode",
        "GOODWILL",
        "note",
        "Two days without data");
  }

  private Answer approve(String token, Answer asked) {
    return post(token, CHANGES + "/" + asked.text("id") + "/approve", null);
  }

  private List<String> entries(String kind) {
    return owner()
        .queryForList(
            "select d_granted || ' ' || ref_type || ' ' || ref_id from balance_entry"
                + " where tenant_id = ? and kind = ?",
            String.class,
            operator,
            kind);
  }

  private List<String> trail() {
    return owner()
        .queryForList(
            "select action || ' ' || actor_id from audit_entry"
                + " where tenant_id = ? and action like 'balance-change.%' order by seq",
            String.class, operator);
  }
}
