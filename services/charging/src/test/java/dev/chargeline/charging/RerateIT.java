package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

class RerateIT extends CorrectionScenes {

  @Test
  void twoPartsOfOneSessionShareTheirRoundingAtTheNewPrice() {
    UUID line = twoParts();
    assertThat(money(line)).isEqualTo("0.002000");
    UUID twice = pricedAt("0.002");

    Answer done = rerated(line, twice);

    assertThat(done.body().get("charges").asInt()).isEqualTo(2);
    assertThat(done.text("oldSum")).isEqualTo("0.002000");
    assertThat(done.text("newSum")).isEqualTo("0.004000");
    assertThat(done.text("requestedBy")).isEqualTo("tomas.billing");
    assertThat(done.text("approvedBy")).isEqualTo("greta.finance");
    assertThat(money(line)).isEqualTo("0.004000");
    assertThat(story(line))
        .containsExactly(
            "RECORD v1 102401 0.002000",
            "REVERSAL v1 -102401 -0.002000",
            "RECORD v2 102401 0.004000",
            "RECORD v1 102399 0.000000",
            "REVERSAL v1 -102399 0.000000",
            "RECORD v2 102399 0.000000");
    assertThat(sent("charge.reversed")).hasSize(2);
    assertThat(sent("charge.recorded").getLast().get("offeringVersionId").asString())
        .isEqualTo(twice.toString());
    everythingAddsUp();
  }

  @Test
  void aSecondReratingIsTheThirdVersion() {
    UUID line = twoParts();
    rerated(line, pricedAt("0.002"));

    Answer done = rerated(line, pricedAt("0.003"));

    assertThat(done.text("oldSum")).isEqualTo("0.004000");
    assertThat(done.text("newSum")).isEqualTo("0.006000");
    assertThat(money(line)).isEqualTo("0.006000");
    assertThat(
            owner()
                .queryForObject(
                    "select max(rating_version) from charge where subscription_id = ?",
                    Integer.class,
                    line))
        .isEqualTo(3);
    everythingAddsUp();
  }

  @Test
  void manySessionsAreDoneInSteps() {
    UUID line = lineOf("POSTPAID", "0.00", 0, false, "0");
    for (int number = 0; number < 120; number++) {
      used(line, "s" + number, 10, STEP, number);
    }

    Answer done = rerated(line, pricedAt("0.002"));

    assertThat(done.body().get("charges").asInt()).isEqualTo(120);
    assertThat(done.text("newSum")).isEqualTo("0.240000");
    assertThat(money(line)).isEqualTo("0.240000");
    everythingAddsUp();
  }

  @Test
  void theVersionOfAnOfferChoosesTheCharges() {
    UUID line = twoParts();
    UUID other = twoParts();
    UUID paid =
        owner()
            .queryForObject(
                "select offering_version_id from charge where id = ?",
                UUID.class,
                chargeOf(line, 0));
    Map<String, Object> wish = new HashMap<>(wish(line, pricedAt("0.002"), false));
    wish.remove("accountIds");
    wish.put("offeringVersionId", paid);

    Answer done = settled(approved(settled(planned(wish))));

    assertThat(done.text("state")).isEqualTo("DONE");
    assertThat(money(line)).isEqualTo("0.004000");
    assertThat(money(other)).isEqualTo("0.002000");
  }

  @Test
  void anOpenSessionIsNotRerated() {
    UUID line = twoParts();
    UUID twice = pricedAt("0.002");
    Answer compared = settled(planned(wish(line, twice, false)));
    Reply session = open(line);
    update(session, asking(using(report(2), 10, 2, STEP), 10));

    assertThat(planned(wish(line, twice, false)).problem()).isEqualTo("session.open");
    Answer refused = approved(compared);

    assertThat(refused.status()).isEqualTo(409);
    assertThat(refused.problem()).isEqualTo("session.open");
  }

  @Test
  void aJobRunsOnce() {
    UUID line = twoParts();
    Answer done = rerated(line, pricedAt("0.002"));

    Answer again = approved(done);

    assertThat(again.status()).isEqualTo(409);
    assertThat(again.problem()).isEqualTo("rerating.not-waiting");
    assertThat(charges(line)).isEqualTo(6);
  }

  @Test
  void aMissingPriceStopsTheJobBeforeAnythingChanges() {
    UUID line = lineOf("POSTPAID", "0.00", 0, false, "0");
    used(line, "1", 40, 1, 0);

    Answer failed = settled(planned(wish(line, pricedAt("0.002"), false)));

    assertThat(failed.text("state")).isEqualTo("FAILED");
    assertThat(failed.text("failure")).isEqualTo("PRICE_MISSING");
    assertThat(charges(line)).isEqualTo(1);
  }

  @Test
  void anApprovalThatComesTooLateIsRefused() {
    UUID line = twoParts();
    Map<String, Object> wish = with(wish(line, pricedAt("0.002"), false), "from", "2027-01-04");
    itIs("2027-04-04T12:00:00Z");
    Answer compared = settled(planned(wish));
    assertThat(compared.text("state")).isEqualTo("COMPARED");

    itIs("2027-04-05T12:00:00Z");
    Answer refused = approved(compared);

    assertThat(refused.status()).isEqualTo(422);
    assertThat(refused.problem()).isEqualTo("rerating.days");
    assertThat(money(line)).isEqualTo("0.002000");
  }

  @Test
  void usageOfAnAllowanceThatIsClosedIsNotPricedAgain() {
    UUID line = lineOf("POSTPAID", "0.00", 1, false, "0");
    Instant noon = Instant.parse("2027-01-31T12:00:00Z");
    itIs("2027-01-31T13:00:00Z");
    arrives(usage(line, "1", 10, STEP, noon, noon.plusSeconds(60)));
    Map<String, Object> wish = with(wish(line, pricedAt("0.002"), false), "from", "2027-01-31");
    itIs("2027-05-01T23:00:00Z");

    Answer failed = settled(planned(with(wish, "to", "2027-01-31")));

    assertThat(failed.text("state")).isEqualTo("FAILED");
    assertThat(failed.text("failure")).isEqualTo("RERATING_DAYS");
    assertThat(charges(line)).isEqualTo(1);
  }

  @Test
  void aWishThatMakesNoSenseIsRefused() {
    UUID line = twoParts();
    UUID offer = pricedAt("0.002");
    Map<String, Object> wish = wish(line, offer, false);

    assertThat(planned(with(wish, "newOfferingVersionId", UUID.randomUUID())).problem())
        .isEqualTo("offer.unknown");
    assertThat(planned(with(wish, "offeringVersionId", offer)).problem())
        .isEqualTo("rerating.scope");
    assertThat(planned(with(wish, "accountIds", List.of())).status()).isBetween(400, 422);
    assertThat(
            planned(with(wish, "accountIds", Stream.generate(UUID::randomUUID).limit(101).toList()))
                .problem())
        .isEqualTo("rerating.scope");
    assertThat(
            planned(with(wish, "accountIds", List.of(accountOf(line), UUID.randomUUID())))
                .problem())
        .isEqualTo("account.unknown");
    assertThat(planned(with(wish, "accountIds", Arrays.asList(accountOf(line), null))).status())
        .isBetween(400, 422);
    Map<String, Object> unknownVersion = with(wish, "offeringVersionId", UUID.randomUUID());
    unknownVersion.remove("accountIds");
    assertThat(planned(unknownVersion).problem()).isEqualTo("offer.unknown");
    assertThat(planned(with(wish, "from", "2026-10-01")).problem()).isEqualTo("rerating.days");
    assertThat(planned(with(wish, "to", "2026-12-01")).status()).isBetween(400, 422);
    assertThat(planned(with(wish, "reason", " ")).status()).isBetween(400, 422);
    assertThat(get(tomas, API + "/rerating-jobs").body().get("items")).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"agent", "finance-controller", "customer"})
  void onlyABillingOperatorPlans(String role) {
    UUID line = twoParts();

    Answer answer =
        post(
            person("somebody", role), API + "/rerating-jobs", wish(line, pricedAt("0.002"), false));

    assertThat(answer.status()).isEqualTo(403);
  }

  @Test
  void thePersonWhoPlannedDoesNotApprove() {
    UUID line = twoParts();
    Answer compared = settled(planned(wish(line, pricedAt("0.002"), false)));
    String path = API + "/rerating-jobs/" + compared.text("id") + "/approve";

    assertThat(post(tomas, path, null).status()).isEqualTo(403);
    assertThat(post(person("tomas.billing", "finance-controller"), path, null).problem())
        .isEqualTo("four-eyes");
    assertThat(money(line)).isEqualTo("0.002000");
  }

  @Test
  void theListOfUsageTellsWhatHappened() {
    UUID line = twoParts();
    rerated(line, pricedAt("0.002"));
    UUID account = accountOf(line);

    JsonNode items =
        get(tomas, API + "/usage?accountId=" + account + "&limit=100").body().get("items");

    assertThat(items).hasSize(6);
    assertThat(items)
        .filteredOn(item -> item.hasNonNull("reversedBy"))
        .hasSize(2)
        .allMatch(item -> item.get("ratingVersion").asInt() == 1);
    assertThat(items).noneMatch(item -> item.get("late").asBoolean());
    assertThat(items)
        .filteredOn(item -> item.hasNonNull("reverses"))
        .allMatch(item -> item.at("/explanation/reason").asString().equals("The price was wrong"));
    JsonNode own =
        get(customerOf(account), API + "/usage?accountId=" + account).body().get("items");
    assertThat(own).hasSize(6);
    assertThat(own).noneMatch(item -> item.at("/explanation").hasNonNull("reason"));
    assertThat(get(customerOf(UUID.randomUUID()), API + "/usage?accountId=" + account).status())
        .isEqualTo(404);
  }

  private UUID twoParts() {
    UUID line = lineOf("POSTPAID", "0.00", 0, false, "0");
    arrives(
        usage(line, "1", 10, STEP + 1, MORNING, MORNING.plusSeconds(60))
            .put("chargingId", "900")
            .put("isFinal", false),
        usage(line, "2", 10, STEP - 1, MORNING.plusSeconds(60), MORNING.plus(Duration.ofMinutes(2)))
            .put("chargingId", "900")
            .put("part", 2));
    return line;
  }

  private static Map<String, Object> with(Map<String, Object> wish, String field, Object value) {
    Map<String, Object> changed = new HashMap<>(wish);
    changed.put(field, value);
    return changed;
  }
}
