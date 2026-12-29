package dev.chargeline.platform.messaging;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.KafkaException;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.Header;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.PessimisticLockingFailureException;

final class PollListener {

  interface Pauses {
    void pause(TopicPartition partition, Duration delay);
  }

  private record Stop(long offset, int tries, Duration delay) {}

  private record Received(ConsumerRecord<String, String> record, Envelope event) {

    TopicPartition partition() {
      return new TopicPartition(record.topic(), record.partition());
    }
  }

  private static final Logger LOG = LoggerFactory.getLogger(PollListener.class);
  private static final Duration DURING_AN_OUTAGE = Duration.ofSeconds(1);
  private static final int TRIES_FOR_A_BUSY_KEY = 20;
  private static final Duration BETWEEN_TRIES = Duration.ofMillis(200);
  private static final int MOST_OF_ONE_KEY = 50;

  private final EventConsumer consumer;
  private final EventWork work;
  private final DeadLetterTopics dead;
  private final List<Duration> retries;
  private final Duration strictRetry;
  private final Traces traces;
  private final ExecutorService lanes;
  private final Map<TopicPartition, Stop> stops = new ConcurrentHashMap<>();

  PollListener(
      EventConsumer consumer,
      EventWork work,
      DeadLetterTopics dead,
      List<Duration> retries,
      Duration strictRetry,
      Traces traces) {
    this.consumer = consumer;
    this.work = work;
    this.dead = dead;
    this.retries = retries;
    this.strictRetry = strictRetry;
    this.traces = traces;
    this.lanes =
        consumer.lanes() == 0
            ? null
            : Executors.newFixedThreadPool(consumer.lanes(), Thread.ofVirtual().factory());
  }

  long stoppedPartitions() {
    return stops.values().stream().filter(stop -> stop.tries() > retries.size()).count();
  }

  void forget(Iterable<TopicPartition> partitions) {
    partitions.forEach(stops::remove);
  }

  void handle(List<ConsumerRecord<String, String>> records, Consumer<?, ?> kafka, Pauses pauses) {
    Map<TopicPartition, Stop> earlier = new HashMap<>(stops);
    Map<TopicPartition, Long> next = new LinkedHashMap<>();
    List<Received> alone = new ArrayList<>();
    List<Received> together = new ArrayList<>();
    for (ConsumerRecord<String, String> record : records) {
      Received received = new Received(record, readable(record));
      Stop stop = earlier.get(received.partition());
      boolean triedBefore = stop != null && stop.offset() == record.offset();
      (received.event() == null || triedBefore ? alone : together).add(received);
      next.put(received.partition(), record.offset() + 1);
    }
    forget(next.keySet());
    alone.forEach(received -> handleAlone(received, earlier));
    if (lanes == null) {
      grouped(together, received -> received.event().tenantId())
          .forEach(batch -> handleTogether(batch, earlier));
    } else {
      handleInLanes(together, earlier);
    }
    finish(next, kafka, pauses);
  }

  private <K> Collection<List<Received>> grouped(
      List<Received> records, Function<Received, K> group) {
    return records.stream()
        .filter(received -> !isBehindAStop(received))
        .collect(Collectors.groupingBy(group, LinkedHashMap::new, Collectors.toList()))
        .values();
  }

  private void handleInLanes(List<Received> records, Map<TopicPartition, Stop> earlier) {
    List<Callable<Void>> work = new ArrayList<>();
    grouped(records, received -> List.of(received.event().tenantId(), received.event().key()))
        .forEach(
            ofOneKey ->
                work.add(
                    () -> {
                      for (int from = 0; from < ofOneKey.size(); from += MOST_OF_ONE_KEY) {
                        int to = Math.min(from + MOST_OF_ONE_KEY, ofOneKey.size());
                        grouped(ofOneKey.subList(from, to), received -> true)
                            .forEach(batch -> handleTogether(batch, earlier));
                      }
                      return null;
                    }));
    try {
      for (Future<Void> done : lanes.invokeAll(work)) {
        done.get();
      }
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("stopped while messages were handled", stopped);
    } catch (ExecutionException failed) {
      throw new IllegalStateException(failed.getCause());
    }
  }

  private void handleTogether(List<Received> batch, Map<TopicPartition, Stop> earlier) {
    UUID tenant = batch.getFirst().event().tenantId();
    traced(
        batch,
        () -> patiently(tenant, batch.stream().map(Received::event).toList()),
        failure -> {
          if (work.isOutage(failure) || isBusy(failure)) {
            LOG.warn("{} waits for the database", consumer.name());
            batch.forEach(received -> stop(received, 0, DURING_AN_OUTAGE));
          } else if (batch.size() == 1) {
            failed(batch.getFirst(), 1, failure);
          } else {
            batch.forEach(received -> handleAlone(received, earlier));
          }
        });
  }

  private void handleAlone(Received received, Map<TopicPartition, Stop> earlier) {
    if (isBehindAStop(received)) {
      return;
    }
    ConsumerRecord<String, String> record = received.record();
    Stop stop = earlier.get(received.partition());
    int tries = stop != null && stop.offset() == record.offset() ? stop.tries() : 0;
    traced(
        List.of(received),
        () -> {
          Envelope event =
              received.event() == null ? Envelope.read(record.value()) : received.event();
          patiently(event.tenantId(), List.of(event));
        },
        failure -> {
          if (work.isOutage(failure) || isBusy(failure)) {
            LOG.warn("{} waits for the database", consumer.name());
            stop(received, tries, DURING_AN_OUTAGE);
          } else {
            failed(received, tries + 1, failure);
          }
        });
  }

  private void patiently(UUID tenant, List<Envelope> events) {
    for (int tries = 1; ; tries++) {
      try {
        work.process(consumer, tenant, events);
        return;
      } catch (PessimisticLockingFailureException busy) {
        if (!isBusy(busy) || tries == TRIES_FOR_A_BUSY_KEY) {
          throw busy;
        }
        rest(busy);
      }
    }
  }

  private boolean isBusy(RuntimeException failure) {
    return lanes != null && failure instanceof PessimisticLockingFailureException;
  }

  private static void rest(PessimisticLockingFailureException busy) {
    try {
      Thread.sleep(BETWEEN_TRIES);
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
      throw busy;
    }
  }

  private void traced(
      List<Received> batch, Runnable handle, java.util.function.Consumer<RuntimeException> failed) {
    traces.handling(
        KafkaBroker.DESTINATION,
        batch.getFirst().record().topic(),
        consumer.name(),
        batch.stream().map(received -> traceparent(received.record())).toList(),
        handle,
        failed);
  }

  private static String traceparent(ConsumerRecord<String, String> record) {
    Header header = record.headers().lastHeader(Traces.HEADER);
    return header == null || header.value() == null
        ? null
        : new String(header.value(), StandardCharsets.US_ASCII);
  }

  private void failed(Received received, int tries, RuntimeException failure) {
    ConsumerRecord<String, String> record = received.record();
    if (tries == 1) {
      LOG.warn("{} cannot handle {}", consumer.name(), placeOf(received), failure);
    }
    if (tries <= retries.size() && !(failure instanceof MessageRefused)) {
      stop(received, tries, retries.get(tries - 1));
    } else if (consumer.strict()) {
      LOG.error("{} is stopped by {}", consumer.name(), placeOf(received));
      stop(received, retries.size() + 1, strictRetry);
    } else if (dead.keep(consumer.name(), record, tries, failure)) {
      LOG.error("{} gave up on {}, it is a dead letter now", consumer.name(), placeOf(received));
    } else {
      stop(received, tries - 1, DURING_AN_OUTAGE);
    }
  }

  private void finish(Map<TopicPartition, Long> next, Consumer<?, ?> kafka, Pauses pauses) {
    Map<TopicPartition, OffsetAndMetadata> commits = new HashMap<>();
    next.forEach(
        (partition, end) -> {
          Stop stop = stops.get(partition);
          commits.put(partition, new OffsetAndMetadata(stop == null ? end : stop.offset()));
          if (stop != null) {
            kafka.seek(partition, stop.offset());
            pauses.pause(partition, stop.delay());
          }
        });
    try {
      kafka.commitSync(commits);
    } catch (KafkaException notCommitted) {
      LOG.warn("{} could not commit, the inbox drops what comes again", consumer.name());
    }
  }

  private boolean isBehindAStop(Received received) {
    Stop stop = stops.get(received.partition());
    return stop != null && stop.offset() <= received.record().offset();
  }

  private void stop(Received received, int tries, Duration delay) {
    stops.merge(
        received.partition(),
        new Stop(received.record().offset(), tries, delay),
        (known, later) -> known.offset() <= later.offset() ? known : later);
  }

  private static Envelope readable(ConsumerRecord<String, String> record) {
    try {
      return Envelope.read(record.value());
    } catch (MessageRefused unreadable) {
      return null;
    }
  }

  private static String placeOf(Received received) {
    String place = received.partition() + "@" + received.record().offset();
    return received.event() == null ? place : received.event().id() + " at " + place;
  }
}
