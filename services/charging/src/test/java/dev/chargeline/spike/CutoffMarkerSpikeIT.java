package dev.chargeline.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.zaxxer.hikari.HikariDataSource;
import dev.chargeline.platform.test.LocalServices;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class CutoffMarkerSpikeIT {

  private static final int PARTITIONS = 12;
  private static final int WRITERS = 16;
  private static final int RELAYS = 2;
  private static final int LONGEST_HOLD_MILLIS = 500;
  private static final int ROUNDS = Integer.getInteger("spike.rounds", 50);
  private static final Map<String, Object> KAFKA =
      Map.of("bootstrap.servers", LocalServices.kafkaAddress());

  private final HikariDataSource dataSource =
      BalanceSchema.pool(
          LocalServices.postgres().url("charging"),
          LocalServices.postgres().password("charging_owner"),
          WRITERS + RELAYS + 1,
          30,
          5_000);
  private final BalanceSchema schema = new BalanceSchema(dataSource);
  private final JdbcClient database = JdbcClient.create(dataSource);
  private final TransactionTemplate transaction =
      new TransactionTemplate(new DataSourceTransactionManager(dataSource));

  @BeforeEach
  void createTablesAndTopic() {
    schema.create();
    try (Admin admin = Admin.create(KAFKA)) {
      admin
          .createTopics(List.of(new NewTopic(MarkerRelay.TOPIC, PARTITIONS, (short) 1)))
          .all()
          .toCompletionStage()
          .toCompletableFuture()
          .join();
    }
  }

  @AfterEach
  void dropTablesAndTopic() {
    try (Admin admin = Admin.create(KAFKA)) {
      admin
          .deleteTopics(List.of(MarkerRelay.TOPIC))
          .all()
          .toCompletionStage()
          .toCompletableFuture()
          .join();
    }
    schema.drop();
    dataSource.close();
  }

  @Test
  void markerIsLast() throws Exception {
    List<Event> events = eventsOf(ROUNDS, true);

    assertThat(markers(events)).hasSize(ROUNDS * PARTITIONS);
    assertThat(chargesAfterALaterMarker(events)).isEmpty();
    assertThat(markersWithAWrongCount(events)).isEmpty();
    writeWaitingTimes();
  }

  @Test
  void controlMarkerSentLikeAnyOtherRowIsNotLast() throws Exception {
    List<Event> events = eventsOf(20, false);

    assertThat(markers(events)).hasSize(20 * PARTITIONS);
    assertThat(chargesAfterALaterMarker(events)).isNotEmpty();
  }

  private List<Event> eventsOf(int rounds, boolean held) throws Exception {
    AtomicBoolean writing = new AtomicBoolean(true);
    AtomicBoolean relaying = new AtomicBoolean(true);
    try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
        Producer<String, String> producer =
            new KafkaProducer<>(KAFKA, new StringSerializer(), new StringSerializer())) {
      MarkerRelay relay = new MarkerRelay(database, transaction, producer);
      Collection<Future<?>> writers = repeat(threads, WRITERS, writing, this::writeCharges);
      Collection<Future<?>> relays =
          repeat(
              threads,
              RELAYS,
              relaying,
              () -> {
                relay.relayOnce();
                pauseExactly(10);
              });
      try {
        for (int round = 0; round < rounds; round++) {
          pause(200);
          transaction.executeWithoutResult(ignored -> writeMarkers(held));
        }
        writing.set(false);
        finish(writers);
        await().atMost(Duration.ofSeconds(30)).until(() -> waiting() == 0);
      } finally {
        writing.set(false);
        relaying.set(false);
      }
      finish(relays);
    }
    return published();
  }

  private static void finish(Collection<Future<?>> threads) throws Exception {
    for (Future<?> thread : threads) {
      thread.get();
    }
  }

  private static Collection<Future<?>> repeat(
      ExecutorService threads, int count, AtomicBoolean running, Runnable work) {
    Collection<Future<?>> started = new ArrayList<>();
    for (int thread = 0; thread < count; thread++) {
      started.add(
          threads.submit(
              () -> {
                while (running.get()) {
                  work.run();
                }
              }));
    }
    return started;
  }

  private void writeCharges() {
    ThreadLocalRandom random = ThreadLocalRandom.current();
    int hold = random.nextInt(LONGEST_HOLD_MILLIS + 1);
    int before = random.nextInt(hold + 1);
    transaction.executeWithoutResult(
        status -> {
          writeCharge();
          pauseExactly(before);
          writeCharge();
          pauseExactly(hold - before);
          if (random.nextInt(20) == 0) {
            status.setRollbackOnly();
          }
        });
  }

  private void writeCharge() {
    database
        .sql(
            "insert into outbox_event (tenant_id, type, partition, payload)"
                + " values (?, 'charge.recorded', ?, '{}')")
        .params(BalanceSchema.TENANT, ThreadLocalRandom.current().nextInt(PARTITIONS))
        .update();
  }

  private void writeMarkers(boolean held) {
    database
        .sql(
            "insert into outbox_event (tenant_id, type, partition, payload, held)"
                + " select ?, 'cutoff.reached', p, '{}', ? from generate_series(0, ?) p")
        .params(BalanceSchema.TENANT, held, PARTITIONS - 1)
        .update();
  }

  private long waiting() {
    return database
        .sql("select count(*) from outbox_event where published_at is null")
        .query(Long.class)
        .single();
  }

  private static List<Event> published() {
    List<TopicPartition> partitions =
        IntStream.range(0, PARTITIONS)
            .mapToObj(number -> new TopicPartition(MarkerRelay.TOPIC, number))
            .toList();
    try (KafkaConsumer<String, String> consumer =
        new KafkaConsumer<>(KAFKA, new StringDeserializer(), new StringDeserializer())) {
      consumer.assign(partitions);
      consumer.seekToBeginning(partitions);
      int end =
          Math.toIntExact(
              consumer.endOffsets(partitions).values().stream().mapToLong(Long::longValue).sum());
      List<Event> events = new ArrayList<>();
      long deadline = System.nanoTime() + Duration.ofMinutes(1).toNanos();
      while (events.size() < end) {
        assertThat(System.nanoTime())
            .as("%s of %s events", events.size(), end)
            .isLessThan(deadline);
        consumer.poll(Duration.ofSeconds(1)).forEach(stored -> events.add(Event.of(stored)));
      }
      return events;
    }
  }

  private static List<Event> markers(List<Event> events) {
    return events.stream().filter(Event::marker).toList();
  }

  private static List<Event> chargesAfterALaterMarker(List<Event> events) {
    long[] highestMarker = new long[PARTITIONS];
    List<Event> late = new ArrayList<>();
    for (Event event : events) {
      if (event.marker()) {
        highestMarker[event.partition()] = Math.max(highestMarker[event.partition()], event.txid());
      } else if (event.txid() < highestMarker[event.partition()]) {
        late.add(event);
      }
    }
    return late;
  }

  private static List<Event> markersWithAWrongCount(List<Event> events) {
    long[] charges =
        events.stream().filter(event -> !event.marker()).mapToLong(Event::txid).sorted().toArray();
    return markers(events).stream()
        .filter(marker -> marker.chargesBefore() != below(charges, marker.txid()))
        .toList();
  }

  private static long below(long[] sorted, long txid) {
    int low = 0;
    int high = sorted.length;
    while (low < high) {
      int middle = (low + high) >>> 1;
      if (sorted[middle] < txid) {
        low = middle + 1;
      } else {
        high = middle;
      }
    }
    return low;
  }

  private void writeWaitingTimes() throws IOException {
    String line =
        database
            .sql(
                "select format('{\"rounds\": %s, \"markers\": %s, \"charges\": %s,"
                    + " \"marker_wait_ms_p50\": %s, \"marker_wait_ms_p99\": %s,"
                    + " \"marker_wait_ms_max\": %s}', :rounds::int, count(*) filter (where held),"
                    + " count(*) filter (where not held),"
                    + " round(percentile_cont(0.5) within group (order by wait) filter (where held)),"
                    + " round(percentile_cont(0.99) within group (order by wait) filter (where held)),"
                    + " round(max(wait) filter (where held)))"
                    + " from (select held, (extract(epoch from published_at - created_at)"
                    + " * 1000)::float8 as wait from outbox_event) waits")
            .param("rounds", ROUNDS)
            .query(String.class)
            .single();
    Path result = Path.of("target", "spikes", "s5", "result.json");
    Files.createDirectories(result.getParent());
    Files.writeString(result, line + "\n");
  }

  private static void pause(int longestMillis) {
    pauseExactly(ThreadLocalRandom.current().nextInt(longestMillis + 1));
  }

  private static void pauseExactly(int millis) {
    try {
      Thread.sleep(millis);
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(stopped);
    }
  }

  private record Event(boolean marker, int partition, long txid, long chargesBefore) {

    private static Event of(ConsumerRecord<String, String> stored) {
      String[] parts = stored.value().split(" ");
      return new Event(
          parts[0].equals("cutoff.reached"),
          stored.partition(),
          Long.parseLong(parts[1]),
          Long.parseLong(parts[2]));
    }
  }
}
