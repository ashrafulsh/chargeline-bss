package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.chargeline.platform.test.LocalServices;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.node.ObjectNode;

class OfferCacheIT extends CatalogTest {

  private static final String QUERY = "from offering_version";

  @Autowired private StringRedisTemplate redis;
  @Autowired private MeterRegistry metrics;

  @Test
  void aHundredReadersOfAnEmptyCacheAskTheDatabaseOnce() {
    published("LK-POST-20", terms("20.00"));

    trips.during(
        () -> {
          try (ExecutorService people = Executors.newFixedThreadPool(100)) {
            List<CompletableFuture<Answer>> answers =
                IntStream.range(0, 100)
                    .mapToObj(person -> CompletableFuture.supplyAsync(() -> read(SELLABLE), people))
                    .toList();
            assertThat(answers)
                .allSatisfy(
                    answer -> assertThat(answer.join().codes()).containsExactly("LK-POST-20"));
          }
        });

    assertThat(offerQueries()).isEqualTo(1);
  }

  @Test
  void theFirstReadAfterPublishingShowsTheNewVersion() {
    Answer first = published("LK-POST-20", terms("20.00"));
    assertThat(price()).isEqualTo("20.00");
    Answer second = publish(save(nextDraft(first), terms("21.00")));

    assertThat(price()).isEqualTo("21.00");
    assertThat(redis.opsForValue().get("cl:" + operator + ":offers:rev")).isEqualTo("2");
    retire(second);
    assertThat(read(SELLABLE).codes()).isEmpty();
  }

  @Test
  void everyKeyHasAnEnd() {
    published("LK-POST-20", terms("20.00"));
    read(SELLABLE);

    String list = "cl:" + operator + ":offers:STAFF:CONSUMER:1";
    assertThat(redis.getExpire(list)).isBetween(590L, 660L);
    assertThat(redis.getExpire("cl:" + operator + ":offers:rev")).isBetween(86_000L, 86_400L);
  }

  @Test
  void aBusinessOfferIsNeverInTheListOfAConsumerWhoeverAsksFirst() {
    ObjectNode business = terms("20.00");
    business.putArray("segments").add("BUSINESS");
    published("LK-BUSINESS", business);

    String consumer = SELLABLE + "?segment=CONSUMER";
    String company = SELLABLE + "?segment=BUSINESS";
    assertThat(read(company).codes()).containsExactly("LK-BUSINESS");
    assertThat(read(consumer).codes()).isEmpty();

    published("LK-CONSUMER", terms("20.00"));
    assertThat(read(consumer).codes()).containsExactly("LK-CONSUMER");
    assertThat(read(company).codes()).containsExactly("LK-BUSINESS");
    assertThat(read(consumer).codes()).containsExactly("LK-CONSUMER");
  }

  @Test
  void aListOfOneOperatorIsNeverReadByAnother() {
    published("LK-POST-20", terms("20.00"));
    assertThat(read(SELLABLE).codes()).containsExactly("LK-POST-20");

    String stranger = LocalServices.identity().staff(newOperator(), "agent");
    assertThat(callWith(stranger, HttpMethod.GET, SELLABLE, null, null).codes()).isEmpty();
  }

  @Test
  void withoutRedisTheListComesFromTheDatabaseAndOffersCanBePublished() {
    Answer first = published("LK-POST-20", terms("20.00"));
    LocalServices.pauseRedis();

    double before = metrics.counter("cl.offer.cache.hits", "result", "off").count();
    assertThat(price()).isEqualTo("20.00");
    publish(save(nextDraft(first), terms("21.00")));
    assertThat(price()).isEqualTo("21.00");
    assertThat(metrics.counter("cl.offer.cache.hits", "result", "off").count())
        .isEqualTo(before + 2);

    LocalServices.resumeAll();
    await()
        .atMost(Duration.ofSeconds(20))
        .untilAsserted(
            () -> {
              double hits = hits();
              assertThat(price()).isEqualTo("21.00");
              assertThat(hits()).isEqualTo(hits + 1);
            });
  }

  @Test
  void aFullPageAndALongerOneAreBothRight() {
    published("LK-A", terms("1.00"));
    published("LK-B", terms("1.00"));

    assertThat(read(SELLABLE + "?limit=1").codes()).containsExactly("LK-A");
    assertThat(read(SELLABLE).codes()).containsExactly("LK-A", "LK-B");
    assertThat(read(SELLABLE + "?limit=100").codes()).containsExactly("LK-A", "LK-B");
  }

  private double hits() {
    return metrics.counter("cl.offer.cache.hits", "result", "hit").count();
  }

  private String price() {
    return read(SELLABLE).body().get("items").get(0).get("monthlyPrice").get("net").asString();
  }

  private long offerQueries() {
    return trips.seen().stream().filter(sql -> sql.contains(QUERY)).count();
  }
}
