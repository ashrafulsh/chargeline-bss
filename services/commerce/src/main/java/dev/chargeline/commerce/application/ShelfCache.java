package dev.chargeline.commerce.application;

import dev.chargeline.commerce.domain.CustomerSegment;
import dev.chargeline.commerce.domain.SalesChannel;
import dev.chargeline.platform.core.TenantContext;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

@Component
class ShelfCache {

  static final int WIDTH = 26;

  private static final Logger LOG = LoggerFactory.getLogger(ShelfCache.class);
  private static final Duration LONGEST = Duration.ofMinutes(10);
  private static final int JITTER_MILLIS = 60_000;
  private static final int LARGEST_VALUE = 100 * 1024;
  private static final Duration REST_AFTER_OUTAGE = Duration.ofSeconds(5);
  private static final String COUNTER_LIFE = String.valueOf(Duration.ofDays(1).toSeconds());

  @SuppressWarnings("rawtypes")
  private static final RedisScript<List> LOOK =
      RedisScript.of(
          """
          local rev = redis.call('get', KEYS[1]) or '0'
          return {rev, redis.call('get', KEYS[2] .. rev)}
          """,
          List.class);

  private static final RedisScript<Long> RAISE =
      RedisScript.of(
          """
          local rev = redis.call('incr', KEYS[1])
          redis.call('expire', KEYS[1], ARGV[1])
          return rev
          """,
          Long.class);

  private record Look(String key, Shelf shelf) {}

  private final StringRedisTemplate redis;
  private final Clock clock;
  private final MeterRegistry metrics;
  private final Map<String, CompletableFuture<Shelf>> loading = new ConcurrentHashMap<>();
  private volatile Instant restingUntil = Instant.MIN;

  ShelfCache(StringRedisTemplate redis, Clock clock, MeterRegistry metrics) {
    this.redis = redis;
    this.clock = clock;
    this.metrics = metrics;
  }

  Shelf read(SalesChannel channel, CustomerSegment segment, Supplier<Shelf> database) {
    Look look = look(channel, segment);
    if (look == null) {
      return counted("off", database.get());
    }
    if (look.shelf() != null) {
      return counted("hit", look.shelf());
    }
    CompletableFuture<Shelf> mine = new CompletableFuture<>();
    CompletableFuture<Shelf> theirs = loading.putIfAbsent(look.key(), mine);
    if (theirs != null) {
      return counted("waited", waitFor(theirs));
    }
    try {
      Look again = look(channel, segment);
      Shelf shelf =
          again == null || again.shelf() == null ? counted("miss", database.get()) : again.shelf();
      if (again != null && again.shelf() == null) {
        keep(again.key(), shelf);
      }
      mine.complete(shelf);
      return shelf;
    } catch (RuntimeException failed) {
      mine.completeExceptionally(failed);
      throw failed;
    } finally {
      loading.remove(look.key());
    }
  }

  void renew() {
    try {
      redis.execute(RAISE, List.of(counter()), COUNTER_LIFE);
    } catch (DataAccessException outage) {
      LOG.warn(
          "the list of sellable offers may stay old for 11 minutes, Redis does not answer: {}",
          outage.getMessage());
    }
  }

  private Look look(SalesChannel channel, CustomerSegment segment) {
    if (clock.instant().isBefore(restingUntil)) {
      return null;
    }
    String prefix = prefix() + channel + ":" + segment + ":";
    try {
      List<?> answer = redis.execute(LOOK, List.of(counter(), prefix));
      Shelf shelf =
          answer.size() < 2 || answer.get(1) == null
              ? null
              : OfferTable.JSON.readValue((String) answer.get(1), Shelf.class);
      return new Look(
          prefix + answer.getFirst(),
          shelf != null && shelf.isRightAt(clock.instant()) ? shelf : null);
    } catch (DataAccessException outage) {
      rest(outage);
      return null;
    }
  }

  private void keep(String key, Shelf shelf) {
    String value = OfferTable.JSON.writeValueAsString(shelf);
    Duration life = life(shelf);
    if (value.getBytes(StandardCharsets.UTF_8).length > LARGEST_VALUE || !life.isPositive()) {
      return;
    }
    try {
      redis.opsForValue().set(key, value, life);
    } catch (DataAccessException outage) {
      rest(outage);
    }
  }

  private Duration life(Shelf shelf) {
    Duration usual = LONGEST.plusMillis(ThreadLocalRandom.current().nextInt(JITTER_MILLIS));
    if (shelf.until() == null) {
      return usual;
    }
    Duration right = Duration.ofMillis(Duration.between(clock.instant(), shelf.until()).toMillis());
    return right.compareTo(usual) < 0 ? right : usual;
  }

  private void rest(DataAccessException outage) {
    restingUntil = clock.instant().plus(REST_AFTER_OUTAGE);
    LOG.warn("sellable offers come from the database, Redis fails: {}", outage.getMessage());
  }

  private Shelf counted(String result, Shelf shelf) {
    metrics.counter("cl.offer.cache.hits", "result", result).increment();
    return shelf;
  }

  private static Shelf waitFor(CompletableFuture<Shelf> theirs) {
    try {
      return theirs.join();
    } catch (CompletionException failed) {
      throw failed.getCause() instanceof RuntimeException cause ? cause : failed;
    }
  }

  private static String counter() {
    return prefix() + "rev";
  }

  private static String prefix() {
    return "cl:" + TenantContext.require() + ":offers:";
  }
}
