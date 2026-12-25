package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.platform.test.LocalServices;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.JsonNode;

class BalancesIT extends ApiTest {

  @Autowired private StringRedisTemplate redis;

  private UUID account;
  private String agent;

  @BeforeEach
  void aLineWithAPlan() {
    itIs(JANUARY);
    account = account("PREPAID");
    topUp(account, "20.00");
    line(account, main(plan("10.00", 3072), JANUARY));
    agent = person("nadia.agent", "agent");
  }

  @Test
  void aPersonSeesEveryBucketWithItsOffer() {
    Answer seen = get(agent, balances(account));

    assertThat(seen.status()).isEqualTo(200);
    assertThat(seen.text("kind")).isEqualTo("PREPAID");
    assertThat(seen.text("currency")).isEqualTo("EUR");
    assertThat(seen.text("periodEnd")).isEqualTo(FEBRUARY);
    JsonNode data = bucket(seen, "ALLOWANCE");
    assertThat(data.get("offer").asString()).isEqualTo("Plan of 10.00");
    assertThat(data.get("line").asString()).startsWith("+999");
    assertThat(data.get("free").asString()).isEqualTo(3072 * MIB + ".000000");
    assertThat(data.get("validTo").asString()).isEqualTo(FEBRUARY);
    JsonNode wallet = bucket(seen, "WALLET");
    assertThat(wallet.get("granted").asString()).isEqualTo("20.000000");
    assertThat(wallet.get("used").asString()).isEqualTo("12.000000");
    assertThat(wallet.get("free").asString()).isEqualTo("8.000000");
    assertThat(wallet.has("subscriptionId")).isFalse();
  }

  @Test
  void aBucketThatIsOverIsNotShown() {
    itIs("2027-02-02T00:00:00Z");

    Answer seen = get(agent, balances(account));

    assertThat(seen.body().get("buckets")).hasSize(1);
  }

  @Test
  void aCustomerSeesTheirOwnAccountOnly() {
    UUID other = account("PREPAID");
    String mira = customerOf(account);

    for (String path : List.of("/balances", "/balance-entries")) {
      assertThat(get(mira, API + "/accounts/" + account + path).status()).isEqualTo(200);
      assertThat(get(mira, API + "/accounts/" + other + path).problem())
          .isEqualTo("account.unknown");
      assertThat(get(mira, API + "/accounts/" + UUID.randomUUID() + path).problem())
          .isEqualTo("account.unknown");
      assertThat(get(person("shop", "partner-api"), API + "/accounts/" + account + path).problem())
          .isEqualTo("access.denied");
    }
    get(agent, balances(other));
    assertThat(get(mira, balances(other)).status()).as("from the cache").isEqualTo(404);
  }

  @Test
  void aPersonOfAnotherOperatorSeesNothing() {
    get(agent, balances(account));
    aNewOperator();

    assertThat(get(person("sam.agent", "agent"), balances(account)).status()).isEqualTo(404);
  }

  @Test
  void theAnswerIsKeptForFiveSeconds() {
    String key = "cl:" + operator + ":bal:" + account;
    get(agent, balances(account));

    assertThat(redis.getExpire(key, java.util.concurrent.TimeUnit.MILLISECONDS))
        .isBetween(1L, 5_000L);
    topUp(account, "1.00");
    assertThat(bucket(get(agent, balances(account)), "WALLET").get("free").asString())
        .isEqualTo("8.000000");
    redis.delete(key);
    assertThat(bucket(get(agent, balances(account)), "WALLET").get("free").asString())
        .isEqualTo("9.000000");
  }

  @Test
  void theScreenWorksWithoutRedis() {
    LocalServices.pauseRedis();

    long start = System.nanoTime();
    assertThat(get(agent, balances(account)).status()).isEqualTo(200);
    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(3));
  }

  @Test
  void theEntriesComeInPagesTheNewestFirst() {
    for (int top = 0; top < 7; top++) {
      topUp(account, "1.00");
    }
    List<Long> seen = new ArrayList<>();
    String next = "";
    do {
      Answer page = get(agent, API + "/accounts/" + account + "/balance-entries?limit=4" + next);
      assertThat(page.status()).isEqualTo(200);
      page.body().get("items").forEach(entry -> seen.add(entry.get("id").asLong()));
      next = page.body().has("next") ? "&after=" + page.text("next") : null;
    } while (next != null);

    assertThat(seen).hasSize(10).isSortedAccordingTo(java.util.Comparator.reverseOrder());
    assertThat(seen).doesNotHaveDuplicates();
    JsonNode newest =
        get(agent, API + "/accounts/" + account + "/balance-entries").body().get("items").get(0);
    assertThat(newest.get("kind").asString()).isEqualTo("TOPUP");
    assertThat(newest.get("bucketKind").asString()).isEqualTo("WALLET");
    assertThat(newest.get("granted").asString()).isEqualTo("1.000000");
  }

  @Test
  void anAccountWithTwoHundredBucketsIsShownAtOnce() {
    UUID many = account("PREPAID");
    UUID extra = addOn("1.00", 10);
    Item[] items = new Item[200];
    java.util.Arrays.setAll(items, number -> addOn(extra, JANUARY, FEBRUARY));
    line(many, items);

    Answer[] seen = new Answer[1];
    int queries = trips.during(() -> seen[0] = get(agent, balances(many)));

    assertThat(seen[0].body().get("buckets")).hasSize(201);
    assertThat(queries).as(String.join("\n", trips.seen())).isBetween(1, 6);
  }

  private static String balances(UUID account) {
    return API + "/accounts/" + account + "/balances";
  }

  private static JsonNode bucket(Answer seen, String kind) {
    for (JsonNode bucket : seen.body().get("buckets")) {
      if (bucket.get("kind").asString().equals(kind)) {
        return bucket;
      }
    }
    throw new AssertionError("no " + kind + " in " + seen.body());
  }
}
