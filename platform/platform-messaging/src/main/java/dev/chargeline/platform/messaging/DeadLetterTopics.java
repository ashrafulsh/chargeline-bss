package dev.chargeline.platform.messaging;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.LongSummaryStatistics;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.ToLongFunction;
import java.util.stream.Collectors;
import org.apache.kafka.clients.consumer.CloseOptions;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.Header;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;

final class DeadLetterTopics {

  record Open(TopicPartition topic, String key, long offset, long keptAt) {

    static Open of(ConsumerRecord<String, String> letter) {
      return new Open(
          new TopicPartition(letter.topic(), letter.partition()),
          letter.key(),
          letter.offset(),
          letter.timestamp());
    }
  }

  private interface Reading {
    void with(Consumer<String, String> reader, Collection<TopicPartition> topics);
  }

  static final String REASON = "cl-reason";
  static final String TRIES = "cl-tries";
  static final String FAILED_AT = "cl-failed-at";
  static final String KEY = "cl-key";
  static final String PLACE = "cl-place";

  static final Logger LOG = LoggerFactory.getLogger(DeadLetterTopics.class);
  private static final Duration PATIENCE = Duration.ofSeconds(4);

  private final KafkaTemplate<String, String> kafka;
  private final ConsumerFactory<String, String> consumers;
  private final Clock clock;

  DeadLetterTopics(
      KafkaTemplate<String, String> kafka, ConsumerFactory<String, String> consumers, Clock clock) {
    this.kafka = kafka;
    this.consumers = consumers;
    this.clock = clock;
  }

  static String name(String topic, String consumer) {
    return topic + "." + consumer + ".dlt";
  }

  boolean keep(
      String consumer, ConsumerRecord<String, String> failed, int tries, RuntimeException failure) {
    String place = failed.partition() + "-" + failed.offset();
    ProducerRecord<String, String> letter =
        new ProducerRecord<>(name(failed.topic(), consumer), keyOf(failed, place), failed.value());
    Map.of(
            REASON, reasonOf(failure),
            TRIES, String.valueOf(tries),
            FAILED_AT, clock.instant().toString(),
            KEY, String.valueOf(failed.key()),
            PLACE, place)
        .forEach(
            (name, value) -> letter.headers().add(name, value.getBytes(StandardCharsets.UTF_8)));
    return isStored(letter);
  }

  boolean settle(String topic, String key) {
    return isStored(new ProducerRecord<>(topic, key, null));
  }

  List<Open> open(Collection<String> topics) {
    Map<String, Open> open = new LinkedHashMap<>();
    reading(
        topics.stream().map(topic -> new TopicPartition(topic, 0)).toList(),
        (reader, all) ->
            read(
                reader,
                reader.beginningOffsets(all, PATIENCE),
                reader.endOffsets(all, PATIENCE),
                letter -> {
                  String place = letter.topic() + " " + letter.key();
                  open.remove(place);
                  if (letter.value() != null) {
                    open.put(place, Open.of(letter));
                  }
                }));
    return List.copyOf(open.values());
  }

  List<ConsumerRecord<String, String>> read(Collection<Open> wanted) {
    Map<TopicPartition, LongSummaryStatistics> places =
        wanted.stream()
            .collect(Collectors.groupingBy(Open::topic, Collectors.summarizingLong(Open::offset)));
    Set<Open> missing = new HashSet<>(wanted);
    List<ConsumerRecord<String, String>> letters = new ArrayList<>();
    reading(
        places.keySet(),
        (reader, all) ->
            read(
                reader,
                each(places, LongSummaryStatistics::getMin),
                each(places, offsets -> offsets.getMax() + 1),
                letter -> {
                  if (letter.value() != null && missing.remove(Open.of(letter))) {
                    letters.add(letter);
                  }
                }));
    return letters;
  }

  private void reading(Collection<TopicPartition> topics, Reading reading) {
    if (topics.isEmpty()) {
      return;
    }
    Consumer<String, String> reader = consumers.createConsumer();
    try {
      reader.assign(topics);
      reading.with(reader, topics);
    } finally {
      reader.close(CloseOptions.timeout(Duration.ZERO));
    }
  }

  private static void read(
      Consumer<String, String> reader,
      Map<TopicPartition, Long> from,
      Map<TopicPartition, Long> to,
      java.util.function.Consumer<ConsumerRecord<String, String>> each) {
    from.forEach(reader::seek);
    Set<TopicPartition> unfinished = new HashSet<>(from.keySet());
    unfinished.removeIf(topic -> from.get(topic) >= to.get(topic));
    long deadline = System.nanoTime() + PATIENCE.toNanos();
    while (!unfinished.isEmpty()) {
      if (System.nanoTime() > deadline) {
        throw new KafkaException("the dead letters could not be read in time");
      }
      reader.poll(Duration.ofMillis(200)).forEach(each);
      unfinished.removeIf(topic -> reader.position(topic, PATIENCE) >= to.get(topic));
    }
  }

  private static Map<TopicPartition, Long> each(
      Map<TopicPartition, LongSummaryStatistics> places,
      ToLongFunction<LongSummaryStatistics> offset) {
    return places.entrySet().stream()
        .collect(
            Collectors.toMap(Map.Entry::getKey, place -> offset.applyAsLong(place.getValue())));
  }

  static Map<String, String> headers(ConsumerRecord<String, String> letter) {
    return Arrays.stream(letter.headers().toArray())
        .collect(
            Collectors.toMap(
                Header::key,
                header -> new String(header.value(), StandardCharsets.UTF_8),
                (first, last) -> last));
  }

  private static String keyOf(ConsumerRecord<String, String> failed, String place) {
    try {
      return Envelope.read(failed.value()).id().toString();
    } catch (MessageRefused unreadable) {
      return place;
    }
  }

  static String reasonOf(Throwable failure) {
    if (failure instanceof MessageRefused refused) {
      return refused.getMessage();
    }
    Throwable root = failure;
    while (root.getCause() != null) {
      root = root.getCause();
    }
    return root.getClass().getSimpleName();
  }

  private boolean isStored(ProducerRecord<String, String> letter) {
    try {
      kafka.send(letter).get(PATIENCE.toMillis(), TimeUnit.MILLISECONDS);
      return true;
    } catch (ExecutionException | TimeoutException | KafkaException away) {
      LOG.warn("a dead letter cannot be stored now: {}", away.getClass().getSimpleName());
      return false;
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
      return false;
    }
  }
}
