package dev.chargeline.platform.messaging;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.MultiGauge;
import io.micrometer.core.instrument.Tags;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.ListConsumerGroupOffsetsSpec;
import org.apache.kafka.clients.admin.ListOffsetsResult.ListOffsetsResultInfo;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.admin.TopicDescription;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.KafkaFuture;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.QueueInformation;
import org.springframework.jdbc.core.simple.JdbcClient;

final class Telemetry implements AutoCloseable {

  private record Waiting(String destination, long rows, double age) {}

  private static final Logger LOG = LoggerFactory.getLogger(Telemetry.class);
  private static final int PATIENCE_SECONDS = 4;

  private final String service;
  private final JdbcClient database;
  private final Supplier<Admin> kafkaClient;
  private final AmqpAdmin rabbit;
  private final DeadLetterTopics dead;
  private final EventConsumers consumers;
  private final List<JobQueue> queues;
  private final MultiGauge pending;
  private final MultiGauge oldest;
  private final MultiGauge lag;
  private final MultiGauge deadEvents;
  private final MultiGauge deadJobs;
  private final MultiGauge stopped;
  private Admin kafka;
  private Map<TopicPartition, Long> deadEnds = Map.of();
  private Map<String, Long> deadCounts = Map.of();

  Telemetry(
      String service,
      MeterRegistry metrics,
      JdbcClient database,
      Supplier<Admin> kafkaClient,
      AmqpAdmin rabbit,
      DeadLetterTopics dead,
      EventConsumers consumers,
      List<JobQueue> queues) {
    this.service = service;
    this.database = database;
    this.kafkaClient = kafkaClient;
    this.rabbit = rabbit;
    this.dead = dead;
    this.consumers = consumers;
    this.queues = queues;
    this.pending = MultiGauge.builder("cl.outbox.pending").register(metrics);
    this.oldest = MultiGauge.builder("cl.outbox.oldest").baseUnit("seconds").register(metrics);
    this.lag = MultiGauge.builder("cl.consumer.lag").register(metrics);
    this.deadEvents = deadLetters("kafka", false, metrics);
    this.deadJobs = deadLetters("rabbit", false, metrics);
    this.stopped = deadLetters("kafka", true, metrics);
  }

  private static MultiGauge deadLetters(String source, boolean strict, MeterRegistry metrics) {
    return MultiGauge.builder("cl.dead.letters")
        .tags("source", source, "strict", String.valueOf(strict))
        .register(metrics);
  }

  synchronized void measure() {
    probe("the outbox", this::outbox, pending, oldest);
    probe("the stopped consumers", this::stoppedConsumers, stopped);
    probe("Kafka", this::topics, lag, deadEvents);
    probe("RabbitMQ", this::jobs, deadJobs);
  }

  @Override
  public synchronized void close() {
    if (kafka != null) {
      kafka.close(Duration.ZERO);
    }
  }

  private interface Probe {
    void run() throws Exception;
  }

  private static void probe(String name, Probe probe, MultiGauge... gauges) {
    try {
      probe.run();
    } catch (InterruptedException ended) {
      Thread.currentThread().interrupt();
    } catch (Exception unknown) {
      LOG.warn("{} cannot be measured now: {}", name, unknown.getClass().getSimpleName());
      for (MultiGauge gauge : gauges) {
        gauge.register(List.of(), true);
      }
    }
  }

  private void outbox() {
    List<Waiting> waiting =
        database
            .sql(
                """
                select broker.name as destination,
                       count(event.id) as rows,
                       coalesce(greatest(extract(epoch from now() - min(event.created_at)), 0), 0)
                         as age
                  from unnest(array['kafka', 'rabbit']) as broker(name)
                  left join outbox_event event
                    on event.destination = broker.name
                   and event.published_at is null and not event.held
                 group by broker.name
                """)
            .query(Waiting.class)
            .list();
    pending.register(rows(waiting, "destination", Waiting::destination, Waiting::rows), true);
    oldest.register(rows(waiting, "destination", Waiting::destination, Waiting::age), true);
  }

  private void stoppedConsumers() {
    stopped.register(
        rows(
            consumers.listeners().keySet().stream().filter(EventConsumer::strict).toList(),
            "consumer",
            EventConsumer::name,
            consumer -> consumers.listeners().get(consumer).stoppedPartitions()),
        true);
  }

  private void jobs() {
    deadJobs.register(
        rows(queues, "consumer", JobQueue::name, queue -> messagesIn(queue.deadLetters())), true);
  }

  private long messagesIn(String queue) {
    QueueInformation information = rabbit.getQueueInfo(queue);
    if (information == null) {
      throw new IllegalStateException("no queue " + queue);
    }
    return information.getMessageCount();
  }

  private void topics() throws Exception {
    Collection<EventConsumer> all = consumers.listeners().keySet();
    if (all.isEmpty()) {
      return;
    }
    if (kafka == null) {
      kafka = kafkaClient.get();
    }
    List<String> names =
        all.stream()
            .flatMap(consumer -> Stream.concat(consumer.topics().stream(), deadTopics(consumer)))
            .distinct()
            .toList();
    Map<String, List<TopicPartition>> partitions =
        await(kafka.describeTopics(names).allTopicNames()).values().stream()
            .collect(Collectors.toMap(TopicDescription::name, Telemetry::partitionsOf));
    Map<String, Map<TopicPartition, OffsetAndMetadata>> read =
        await(
            kafka
                .listConsumerGroupOffsets(
                    all.stream()
                        .collect(
                            Collectors.toMap(
                                consumer -> EventConsumers.group(service, consumer),
                                consumer -> new ListConsumerGroupOffsetsSpec())))
                .all());
    Map<TopicPartition, Long> ends = offsets(partitions, OffsetSpec.latest());
    Map<TopicPartition, Long> begins = offsets(partitions, OffsetSpec.earliest());
    lag.register(
        rows(
            all,
            "consumer",
            EventConsumer::name,
            consumer ->
                consumer.topics().stream()
                    .flatMap(topic -> partitions.get(topic).stream())
                    .mapToLong(
                        partition ->
                            unread(
                                ends.get(partition),
                                begins.get(partition),
                                read.get(EventConsumers.group(service, consumer)).get(partition)))
                    .sum()),
        true);
    countDeadEvents(all, ends);
  }

  private void countDeadEvents(Collection<EventConsumer> all, Map<TopicPartition, Long> ends) {
    List<EventConsumer> lenient = all.stream().filter(consumer -> !consumer.strict()).toList();
    List<String> topics = lenient.stream().flatMap(Telemetry::deadTopics).toList();
    Map<TopicPartition, Long> now = new HashMap<>(ends);
    now.keySet().removeIf(partition -> !topics.contains(partition.topic()));
    if (!now.equals(deadEnds)) {
      deadCounts =
          dead.open(topics).stream()
              .collect(
                  Collectors.groupingBy(letter -> letter.topic().topic(), Collectors.counting()));
      deadEnds = now;
    }
    deadEvents.register(
        rows(
            lenient,
            "consumer",
            EventConsumer::name,
            consumer ->
                deadTopics(consumer).mapToLong(topic -> deadCounts.getOrDefault(topic, 0L)).sum()),
        true);
  }

  private static long unread(long end, long begin, OffsetAndMetadata read) {
    boolean fromALostTopic = read != null && read.offset() > end;
    return end - (read == null || fromALostTopic ? begin : Math.max(begin, read.offset()));
  }

  private static Stream<String> deadTopics(EventConsumer consumer) {
    return consumer.strict()
        ? Stream.of()
        : consumer.topics().stream().map(topic -> DeadLetterTopics.name(topic, consumer.name()));
  }

  private static List<TopicPartition> partitionsOf(TopicDescription topic) {
    return topic.partitions().stream()
        .map(partition -> new TopicPartition(topic.name(), partition.partition()))
        .toList();
  }

  private Map<TopicPartition, Long> offsets(
      Map<String, List<TopicPartition>> partitions, OffsetSpec which) throws Exception {
    Map<TopicPartition, ListOffsetsResultInfo> found =
        await(
            kafka
                .listOffsets(
                    partitions.values().stream()
                        .flatMap(Collection::stream)
                        .collect(Collectors.toMap(partition -> partition, partition -> which)))
                .all());
    return found.entrySet().stream()
        .collect(Collectors.toMap(Map.Entry::getKey, entry -> entry.getValue().offset()));
  }

  private static <T> T await(KafkaFuture<T> answer) throws Exception {
    return answer.get(PATIENCE_SECONDS, TimeUnit.SECONDS);
  }

  private static <T> List<MultiGauge.Row<?>> rows(
      Collection<T> things, String tag, Function<T, String> name, Function<T, Number> value) {
    List<MultiGauge.Row<?>> rows = new ArrayList<>();
    for (T thing : things) {
      rows.add(MultiGauge.Row.of(Tags.of(tag, name.apply(thing)), value.apply(thing)));
    }
    return rows;
  }
}
