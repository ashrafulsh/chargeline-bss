package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.platform.test.LocalServices;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpMethod;

class StockIT extends LineTest {

  @Test
  void theSameFileCanBeSentAgain() {
    Answer more = importing(NUMBERS, numbers(8));
    assertThat(more.body().toString()).isEqualTo("{\"added\":3,\"known\":5}");
    assertThat(importing(SIMS, cards(5)).body().toString()).isEqualTo("{\"added\":0,\"known\":5}");
    assertThat(audited("number.import")).isEqualTo(2);
    assertThat(audited("sim.import")).isEqualTo(2);
  }

  @Test
  void oneWrongLineKeepsTheWholeFileOut() {
    Answer refused = importing(NUMBERS, numbers(50) + "+999555O100\n");

    assertThat(refused.status()).isEqualTo(422);
    assertThat(refused.problem()).isEqualTo("import.invalid");
    assertThat(refused.faults()).containsExactly("number.invalid /52");
    assertThat(count("select count(*) from msisdn")).isEqualTo(5);
  }

  @Test
  void aCardNeverChangesItsIdentity() {
    Answer refused =
        importing(
            SIMS,
            """
            iccid,supi
            899990000000000009,imsi-999700000000009
            899990000000000001,imsi-999700000000099
            899990000000000099,imsi-999700000000002
            """);

    assertThat(refused.faults()).containsExactly("sim.differs /3", "sim.differs /4");
    assertThat(count("select count(*) from sim_card")).isEqualTo(5);
  }

  @Test
  void aFileHasAtMostTenThousandLines() {
    assertThat(importing(NUMBERS, numbers(10_001)).faults())
        .containsExactly("lines.too-many /10002");
    assertThat(importing(NUMBERS, numbers(10_000)).body().get("added").asInt()).isEqualTo(9_995);
  }

  @Test
  void numbersAreFoundByTheirEndingAndState() {
    importing(NUMBERS, numbers(130));

    assertThat(texts(numbers("?pattern=02"), "items", "number", "state"))
        .containsExactly("+9995500002 AVAILABLE", "+9995500102 AVAILABLE");
    assertThat(texts(numbers("?pattern=102&state=ASSIGNED"), "items", "number")).isEmpty();
    Answer line = line();
    assertThat(texts(numbers("?state=ASSIGNED"), "items", "number", "subscriptionId"))
        .containsExactly("+9995500000 " + line.id());
    reserve("{\"number\":\"+9995500129\"}");
    assertThat(texts(numbers("?state=RESERVED"), "items", "number", "until"))
        .containsExactly("+9995500129 2027-01-10T09:30:00Z");
  }

  @ParameterizedTest
  @CsvSource({"numbers, number", "sims, iccid"})
  void aListComesInPages(String kind, String name) {
    importing(NUMBERS, numbers(60));
    importing(SIMS, cards(60));
    String path = "/api/commerce/v1/" + kind;

    for (String wish : new String[] {"?limit=40", "?limit=4&pattern=05"}) {
      Answer first = agent(HttpMethod.GET, path + wish, null, null);
      if (first.body().has("next")) {
        Answer second =
            agent(
                HttpMethod.GET,
                path + wish + "&after=" + first.body().get("next").asString(),
                null,
                null);
        assertThat(texts(second, "items", name))
            .hasSize(20)
            .doesNotContainAnyElementsOf(texts(first, "items", name));
      } else {
        assertThat(texts(first, "items", name)).hasSize(1);
      }
    }
  }

  @Test
  void aListCostsTheSameForOneNumberAndForFifty() {
    int one = trips.during(() -> numbers("?limit=1"));
    importing(NUMBERS, numbers(50));
    int fifty = trips.during(() -> numbers("?limit=50"));

    assertThat(fifty).as(String.join("\n", trips.seen())).isEqualTo(one).isLessThanOrEqualTo(3);
  }

  @ParameterizedTest
  @ValueSource(strings = {"?pattern=1", "?pattern=1a", "?pattern=%2B9", "?state=GONE", "?after=x"})
  void anImpossibleSearchIsRefused(String search) {
    assertThat(numbers(search).status()).isEqualTo(400);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "{}",
        "{\"count\":0}",
        "{\"count\":11}",
        "{\"number\":\"9995500001\"}",
        "{\"number\":\"+9995500001\",\"count\":1}"
      })
  void anImpossibleWishIsRefused(String wish) {
    assertThat(reserve(wish).status()).isIn(400, 422);
  }

  @Test
  void aHoldBelongsToThePersonWhoMadeIt() {
    Answer held = reserve("{\"number\":\"+9995500003\"}");
    assertThat(held.status()).isEqualTo(201);
    itIs("2027-01-10T09:10:00Z");
    assertThat(reserve("{\"number\":\"+9995500003\"}").body().get("until").asString())
        .isEqualTo("2027-01-10T09:40:00Z");

    String other =
        LocalServices.identity()
            .token(
                Map.of(
                    "tenant_id", operator.toString(),
                    "roles", List.of("agent"),
                    "preferred_username", "other.person"));
    Answer refused =
        callWith(
            other,
            HttpMethod.POST,
            NUMBERS + "/reservations",
            null,
            "{\"number\":\"+9995500003\"}");
    assertThat(refused.status()).isEqualTo(409);
    assertThat(refused.problem()).isEqualTo("number.not-available");
    assertThat(reserve("{\"number\":\"+9995599999\"}").status()).isEqualTo(409);
  }

  @Test
  void customersSeeNoStock() {
    String own = ownLogin(mira.id());

    assertThat(callWith(own, HttpMethod.GET, NUMBERS, null, null).status()).isEqualTo(403);
    assertThat(callWith(own, HttpMethod.GET, SIMS, null, null).status()).isEqualTo(403);
    assertThat(
            callWith(own, HttpMethod.POST, NUMBERS + "/reservations", null, "{\"count\":1}")
                .status())
        .isEqualTo(403);
  }

  private Answer numbers(String search) {
    return agent(HttpMethod.GET, NUMBERS + search, null, null);
  }
}
