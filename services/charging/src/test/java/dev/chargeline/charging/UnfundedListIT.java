package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class UnfundedListIT extends CapScenes {

  private static final String PATH = API + "/unfunded-usage";

  private String petra;
  private UUID line;

  @BeforeEach
  void usageThatNobodyPays() {
    petra = person("petra", "billing-operator");
    line = lineOf("POSTPAID", "0.00", 1, false, "0");
    late(1, "2027-01-02T10:00:00Z", 5_000);
    late(2, "2027-01-02T22:59:59Z", 1);
    late(3, "2027-01-02T23:00:00Z", 2);
    late(4, "2027-01-04T10:00:00Z", 3);
    send(
        BASE,
        using(withId(report(1), 9L), 10, 1, 77)
            .put("subscriberIdentifier", "imsi-999000000000001"));
  }

  @Test
  void theNewestStandsFirstWithItsListValue() {
    List<JsonNode> all = entries("");

    assertThat(all)
        .extracting(one -> one.get("reason").asString() + " " + one.get("units").asString())
        .containsExactly(
            "NO_LINE 77.000000",
            "CAP " + 3 * CENT + ".000000",
            "CAP " + 2 * CENT + ".000000",
            "CAP " + CENT + ".000000");
    assertThat(all.getFirst().has("listValue")).isFalse();
    assertThat(all.getFirst().has("accountId")).isFalse();
    assertThat(all.get(1).get("listValue").asString()).isEqualTo("0.030000");
    assertThat(all.get(1).get("accountId").asString()).isEqualTo(accountOf(line).toString());
    assertThat(all).allMatch(one -> one.get("currency").asString().equals("EUR"));
  }

  @Test
  void aDayIsADayOfTheOperator() {
    assertThat(entries("?from=2027-01-02&to=2027-01-02")).hasSize(1);
    assertThat(entries("?from=2027-01-03&to=2027-01-04")).hasSize(2);
    assertThat(entries("?reason=NO_LINE")).hasSize(1);
    assertThat(entries("?to=2027-01-01")).isEmpty();
  }

  @Test
  void pagesFollowEachOther() {
    Answer first = get(petra, PATH + "?limit=3");
    Answer second = get(petra, PATH + "?limit=3&after=" + first.text("next"));

    assertThat(first.body().get("items")).hasSize(3);
    assertThat(second.body().get("items")).hasSize(1);
    assertThat(second.body().has("next")).isFalse();
    assertThat(get(petra, PATH + "?reason=CAP&after=" + first.text("next")).status())
        .isEqualTo(400);
  }

  @Test
  void badQuestionsAndOtherPeopleAreRefused() {
    assertThat(get(petra, PATH + "?from=2027-01-03&to=2027-01-02").status()).isEqualTo(400);
    assertThat(get(petra, PATH + "?reason=OTHER").status()).isEqualTo(400);
    assertThat(get(person("nora", "agent"), PATH).status()).isEqualTo(403);
    assertThat(get(customerOf(accountOf(line)), PATH).status()).isEqualTo(403);
  }

  private void late(long chargingId, String end, long cents) {
    Instant at = Instant.parse(end);
    recorded(line, chargingId, 20, cents * CENT, at.minusSeconds(60), at, true);
  }

  private List<JsonNode> entries(String filter) {
    Answer answer = get(petra, PATH + filter);
    assertThat(answer.status()).as(String.valueOf(answer.body())).isEqualTo(200);
    return answer.body().get("items").valueStream().toList();
  }
}
