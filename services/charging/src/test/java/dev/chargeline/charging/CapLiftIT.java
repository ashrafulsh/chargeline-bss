package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

class CapLiftIT extends CapScenes {

  private UUID line;
  private UUID account;

  @BeforeEach
  void aLineThatPaysByBill() {
    owner()
        .update(
            "update nf_registration set notify_prefix = 'https://127.0.0.1:1/' where client_id = ?",
            networkFunction);
    line = lineOf("POSTPAID", "0.00", 1, false, "0");
    account = accountOf(line);
  }

  @Test
  void aLiftLetsUsageGoOnUntilThePeriodEnds() {
    Reply session = roaming(line, 1);
    Reply stopped = roams(session, 2, 5_000 * CENT);
    assertThat(result(stopped)).isEqualTo("QUOTA_LIMIT_REACHED");
    assertThat(told()).containsExactly("REACHED 50.000000");

    Answer lifted = lift(person("nora", "agent"), line);

    assertThat(lifted.status()).as(String.valueOf(lifted.body())).isEqualTo(200);
    assertThat(lifted.body().at("/caps/0/liftedAt").asString()).isEqualTo("2027-01-05T10:00:00Z");
    assertThat(lifted.body().at("/caps/0/limit").asString()).isEqualTo("50.000000");
    assertThat(consents()).containsExactly("nora STAFF roaming-cap-1 2027-01-05");
    assertThat(notices()).containsExactly("REAUTHORIZATION CAP_LIFTED");
    assertThat(sent("audit.recorded")).anyMatch(one -> one.toString().contains("cap.lift"));

    assertThat(result(roams(session, 3, 4_999 * CENT))).isEqualTo("SUCCESS");
    assertThat(told()).containsExactly("REACHED 50.000000");
    roams(session, 4, CENT);
    roams(session, 5, CENT);
    assertThat(told()).containsExactly("REACHED 50.000000", "EXTRA 100.000000");
    assertThat(limit(line, "CAP")).startsWith("50.000000 100.010000 ");
    assertThat(unfunded()).isEmpty();

    Answer again = lift(person("nora", "agent"), line);
    assertThat(again.status()).isEqualTo(409);
    assertThat(again.problem()).isEqualTo("cap.already-lifted");

    itIs("2027-02-02T10:00:00Z");
    JsonNode next = cap(line);
    assertThat(next.get("limit").asString()).isEqualTo("50.000000");
    assertThat(next.get("used").asString()).isEqualTo("0.000000");
    assertThat(next.has("liftedAt")).isFalse();
    everythingAddsUp();
  }

  @Test
  void whatWasNotChargedStaysNotCharged() {
    Reply session = roaming(line, 1);
    roams(session, 2, 5_100 * CENT);
    assertThat(unfunded()).containsExactly("CAP " + 100 * CENT);

    lift(person("nora", "agent"), line);
    roams(session, 3, CENT);

    assertThat(unfunded()).containsExactly("CAP " + 100 * CENT);
    assertThat(limit(line, "CAP")).startsWith("50.000000 50.010000 ");
  }

  @Test
  void aCustomerLiftsOnlyTheirOwnCap() {
    UUID other = lineOf("POSTPAID", "0.00", 1, false, "0");

    Answer foreign = lift(customerOf(accountOf(other)), line);
    Answer own = lift(customerOf(account), line);

    assertThat(foreign.status()).isEqualTo(404);
    assertThat(foreign.problem()).isEqualTo("account.unknown");
    assertThat(own.status()).isEqualTo(200);
    assertThat(consents()).singleElement().asString().contains(" SELF_CARE ");
    assertThat(get(customerOf(accountOf(other)), API + "/accounts/" + account + "/caps").status())
        .isEqualTo(404);
  }

  @Test
  void whoMayNotLiftIsRefused() {
    for (String role : List.of("auditor", "billing-operator", "catalog-manager")) {
      assertThat(lift(person("ole", role), line).status()).as(role).isEqualTo(403);
    }
    assertThat(consents()).isEmpty();
  }

  @Test
  void wordsThatChangedAreNotAConsent() {
    String path = API + "/accounts/" + account + "/caps/";
    String nora = person("nora", "agent");

    Answer old = post(nora, path + "ROAMING/lift", Map.of("textVersion", "roaming-cap-0"));
    Answer none = post(nora, path + "ROAMING/lift", Map.of());
    Answer unknown = post(nora, path + "GAMES/lift", Map.of("textVersion", WORDS));

    assertThat(old.status()).isEqualTo(409);
    assertThat(old.problem()).isEqualTo("cap.text-outdated");
    assertThat(none.status()).isEqualTo(400);
    assertThat(unknown.status()).isEqualTo(404);
    assertThat(unknown.problem()).isEqualTo("cap.unknown");
    assertThat(consents()).isEmpty();
  }

  @Test
  void twoLiftsAtTheSameMomentAreOne() {
    String nora = person("nora", "agent");

    List<Integer> answers =
        atTheSameTime(
            Stream.generate(() -> (Callable<Integer>) () -> lift(nora, line).status())
                .limit(4)
                .toList());

    assertThat(answers).containsOnlyOnce(200);
    assertThat(consents()).hasSize(1);
  }

  @Test
  void aNewDefaultHoldsFromTheNextPeriod() {
    owner()
        .update(
            "update cap_policy set default_amount = 30, extra_notice_amount = 60 where tenant_id = ?",
            operator);

    assertThat(cap(line).get("limit").asString()).isEqualTo("50.000000");
    itIs("2027-02-02T10:00:00Z");
    assertThat(cap(line).get("limit").asString()).isEqualTo("30.000000");
  }

  @Test
  void theCapStandsWithItsPriceAndNotAmongTheBalances() {
    JsonNode cap = cap(line);

    assertThat(cap.get("code").asString()).isEqualTo("ROAMING");
    assertThat(cap.at("/prices")).hasSize(1);
    assertThat(cap.at("/prices/0/net").asString()).isEqualTo("0.002");
    assertThat(cap.at("/prices/0/stepUnits").asLong()).isEqualTo(102_400);
    assertThat(cap.at("/prices/0/unit").asString()).isEqualTo("BYTE");
    Answer balances = get(person("nora", "agent"), API + "/accounts/" + account + "/balances");
    assertThat(balances.body().at("/buckets")).noneMatch(CapLiftIT::isCap);
  }

  @Test
  void anAccountFromBeforeTheCapsGetsOneWhenItIsNeeded() {
    withoutCaps(line);

    Reply created = roaming(line, 1);

    assertThat(created.status()).isEqualTo(201);
    assertThat(limit(line, "CAP")).startsWith("50.000000 0.000000 ");
    everythingAddsUp();
  }

  @Test
  void aCreditLimitBelowWhatIsUsedStopsNewUsageOnly() {
    Reply session = roaming(line, 1);
    roams(session, 2, 2_000 * CENT);
    ObjectNode facts = accountFacts(account, "POSTPAID").put("creditLimit", "10");

    hears("charging-accounts", event("account.changed", account, facts));

    assertThat(limit(line, "CREDIT")).startsWith("10.000000 20.000000 ");
    assertThat(result(roams(session, 3, CENT))).isEqualTo("QUOTA_LIMIT_REACHED");
    assertThat(sent("balance.exhausted")).isEmpty();
    everythingAddsUp();
  }

  private static boolean isCap(JsonNode bucket) {
    return bucket.get("kind").asString().equals("CAP");
  }

  private List<String> consents() {
    return owner()
        .queryForList(
            "select lifted_by || ' ' || channel || ' ' || text_version || ' ' || at::date"
                + " from cap_consent where tenant_id = ?",
            String.class,
            operator);
  }

  private List<String> notices() {
    return owner()
        .queryForList(
            "select kind || ' ' || reason from session_notice where tenant_id = ?",
            String.class,
            operator);
  }
}
