package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

class SellableIT extends CatalogTest {

  private static final String MIDNIGHT_IN_BERLIN = "2027-01-31T23:00:00Z";
  private static final String SECOND_BEFORE = "2027-01-31T22:59:59Z";

  @Test
  void theNextVersionIsSoldFromTheFirstSecondOfItsStart() {
    itIs("2027-01-10T09:00:00Z");
    Answer first = published("LK-POST-20", terms("20.00"));
    ObjectNode later = terms("21.00");
    later.put("sellableFrom", "2027-02-01T00:00:00+01:00");
    assertThat(publish(save(nextDraft(first), later)).body().get("sale").asString())
        .isEqualTo("PLANNED");

    assertThat(numbersAt(SECOND_BEFORE)).containsExactly(1);
    assertThat(numbersAt(MIDNIGHT_IN_BERLIN)).containsExactly(2);
    assertThat(numbersAt("2027-01-10T08:59:59Z")).isEmpty();
  }

  @Test
  void aListReadBeforeTheStartIsNotShownAfterIt() {
    itIs("2027-01-10T09:00:00Z");
    Answer first = published("LK-POST-20", terms("20.00"));
    ObjectNode later = terms("21.00");
    later.put("sellableFrom", MIDNIGHT_IN_BERLIN);
    publish(save(nextDraft(first), later));

    itIs(SECOND_BEFORE);
    assertThat(numbers(SELLABLE)).containsExactly(1);
    assertThat(numbers(SELLABLE)).containsExactly(1);
    itIs(MIDNIGHT_IN_BERLIN);
    assertThat(numbers(SELLABLE)).containsExactly(2);
  }

  @Test
  void customersAndPartnersGetTheirOwnListWhateverTheyAskFor() {
    published("LK-BOTH", terms("20.00"));
    published("LK-STAFF", soldIn("STAFF", "CONSUMER"));
    published("LK-PARTNER", soldIn("PARTNER", "CONSUMER"));
    published("LK-BUSINESS", soldIn("SELF_CARE", "BUSINESS"));

    String asked = SELLABLE + "?channel=STAFF&segment=BUSINESS";
    assertThat(call("customer", HttpMethod.GET, asked, null, null).codes())
        .containsExactly("LK-BOTH");
    assertThat(call("partner-api", HttpMethod.GET, SELLABLE + "?channel=STAFF", null, null).codes())
        .containsExactly("LK-PARTNER");
    assertThat(read(SELLABLE).codes()).containsExactly("LK-BOTH", "LK-STAFF");
    assertThat(read(asked).codes()).isEmpty();
  }

  @Test
  void customersAndPartnersNeverSeeAnOfferBeforeItsStartOrAfterItsEnd() {
    itIs("2027-01-10T09:00:00Z");
    Answer first = published("LK-POST-20", soldEverywhere("20.00"));
    ObjectNode later = soldEverywhere("21.00");
    later.put("sellableFrom", MIDNIGHT_IN_BERLIN);
    publish(save(nextDraft(first), later));

    for (String role : List.of("customer", "partner-api")) {
      assertThat(numbersFor(role, "?at=" + MIDNIGHT_IN_BERLIN)).as(role).containsExactly(1);
      assertThat(numbersFor(role, "?at=2027-01-01T00:00:00Z")).as(role).containsExactly(1);
    }
    assertThat(numbersFor("agent", "?at=" + MIDNIGHT_IN_BERLIN)).containsExactly(2);
  }

  @Test
  void aMomentOutsideEveryCalendarIsRefused() {
    assertThat(read(SELLABLE + "?at=0001-01-01T00:00:00Z").problem()).isEqualTo("moment-invalid");
    assertThat(read(SELLABLE + "?at=yesterday").status()).isEqualTo(400);
    assertThat(read(SELLABLE + "?at=").status()).isEqualTo(400);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        SELLABLE + "?channel=",
        SELLABLE + "?segment=",
        SELLABLE + "?channel=%20STAFF",
        SELLABLE + "?limit=",
        OFFERINGS + "?state="
      })
  void aFilterWithoutAValueIsRefused(String wrong) {
    assertThat(read(wrong).status()).isEqualTo(400);
  }

  private static ObjectNode soldEverywhere(String price) {
    ObjectNode terms = terms(price);
    terms.putArray("channels").add("STAFF").add("SELF_CARE").add("PARTNER");
    return terms;
  }

  private static ObjectNode soldIn(String channel, String segment) {
    ObjectNode terms = terms("20.00");
    terms.putArray("channels").add(channel);
    terms.putArray("segments").add(segment);
    return terms;
  }

  private List<Integer> numbersAt(String moment) {
    return numbers(SELLABLE + "?at=" + moment);
  }

  private List<Integer> numbersFor(String role, String query) {
    return numbers(call(role, HttpMethod.GET, SELLABLE + query, null, null));
  }

  private List<Integer> numbers(String path) {
    return numbers(read(path));
  }

  private static List<Integer> numbers(Answer answer) {
    assertThat(answer.status()).as(String.valueOf(answer.body())).isEqualTo(200);
    return answer.body().get("items").valueStream().map(SellableIT::number).toList();
  }

  private static int number(JsonNode offer) {
    return offer.get("number").asInt();
  }
}
