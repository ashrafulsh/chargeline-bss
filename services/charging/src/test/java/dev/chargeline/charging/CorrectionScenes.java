package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

abstract class CorrectionScenes extends CapScenes {

  static final long STEP = 102_400;
  static final Instant MORNING = Instant.parse("2027-01-04T08:00:00Z");
  private static final Set<String> COMING = Set.of("PLANNED", "APPROVED", "RUNNING");

  String tomas;
  String greta;

  @BeforeEach
  void theTwoPeopleOfACorrection() {
    tomas = person("tomas.billing", "billing-operator");
    greta = person("greta.finance", "finance-controller");
  }

  UUID pricedAt(String amount) {
    UUID offer = UUID.randomUUID();
    ObjectNode facts = offerFacts(offer, "RECURRING", "0.00", 1, "CYCLE", false);
    facts.putArray("allowances");
    ArrayNode prices = facts.withArray("prices");
    ((ObjectNode) prices.get(1)).put("pricePerStep", amount);
    price(facts, 20, "BYTE", amount, STEP);
    hears("charging-offers", event("offering.published", offer, facts));
    return offer;
  }

  void used(UUID line, String id, int group, long units, int minute) {
    Instant start = MORNING.plus(Duration.ofMinutes(minute));
    arrives(usage(line, id, group, units, start, start.plusSeconds(60)));
  }

  static Map<String, Object> wish(UUID line, UUID offer, boolean dryRun) {
    return Map.of(
        "accountIds",
        List.of(accountOf(line)),
        "newOfferingVersionId",
        offer,
        "from",
        "2027-01-01",
        "to",
        "2027-01-05",
        "reason",
        "The price was wrong",
        "dryRun",
        dryRun);
  }

  Answer planned(Map<String, Object> wish) {
    return post(tomas, API + "/rerating-jobs", wish);
  }

  Answer approved(Answer job) {
    return post(greta, API + "/rerating-jobs/" + job.text("id") + "/approve", null);
  }

  Answer settled(Answer job) {
    assertThat(job.status()).as(String.valueOf(job.body())).isLessThan(300);
    String path = API + "/rerating-jobs/" + job.text("id");
    return await()
        .atMost(PATIENCE)
        .until(() -> get(greta, path), found -> !COMING.contains(found.text("state")));
  }

  Answer rerated(UUID line, UUID offer) {
    Answer compared = settled(planned(wish(line, offer, false)));
    assertThat(compared.text("state")).as(String.valueOf(compared.body())).isEqualTo("COMPARED");
    Answer done = settled(approved(compared));
    assertThat(done.text("state")).as(String.valueOf(done.body())).isEqualTo("DONE");
    assertThat(done.body().get("doneCharges").asInt())
        .isEqualTo(done.body().get("charges").asInt());
    assertThat(done.text("doneOldSum")).isEqualTo(done.text("oldSum"));
    assertThat(done.text("doneNewSum")).isEqualTo(done.text("newSum"));
    return done;
  }

  Answer reversed(UUID charge) {
    return post(tomas, API + "/charges/" + charge + "/reverse", Map.of("reason", "Charged wrong"));
  }

  static UUID chargeOf(UUID line, int number) {
    return owner()
        .queryForObject(
            "select id from charge where subscription_id = ? and rating_group is not null"
                + " and source <> 'REVERSAL' order by event_end, rating_version offset ? limit 1",
            UUID.class,
            line,
            number);
  }

  static List<String> story(UUID line) {
    return owner()
        .queryForList(
            "select source || ' v' || rating_version || ' ' || trunc(units) || ' ' || net"
                + " from charge where subscription_id = ? and rating_group is not null"
                + " order by event_end, rating_version, source",
            String.class,
            line);
  }

  static List<String> balances(UUID line) {
    return owner()
        .queryForList(
            "select kind || ' ' || granted || ' ' || used || ' ' || reserved from bucket"
                + " where account_id = ? and (used <> 0 or reserved <> 0 or kind = 'WALLET')"
                + " order by kind, valid_from, id",
            String.class,
            accountOf(line));
  }

  static List<String> unpaid(UUID line) {
    return owner()
        .queryForList(
            "select reason || ' v' || rating_version || ' ' || trunc(units) from unfunded_usage"
                + " where account_id = ? order by at, rating_version, id",
            String.class,
            accountOf(line));
  }
}
