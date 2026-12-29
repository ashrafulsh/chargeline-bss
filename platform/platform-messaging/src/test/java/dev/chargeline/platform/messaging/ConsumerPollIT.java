package dev.chargeline.platform.messaging;

import static dev.chargeline.platform.messaging.Effects.message;
import static dev.chargeline.platform.messaging.Effects.numbered;
import static dev.chargeline.platform.messaging.ProbeApplication.CHARGES;
import static dev.chargeline.platform.messaging.ProbeApplication.FACTS;
import static dev.chargeline.platform.test.TestIdentity.LARKFIELD;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;

import dev.chargeline.platform.core.Uuid7;
import dev.chargeline.platform.test.LocalServices;
import dev.chargeline.platform.test.RoundTrips;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.MockConsumer;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataAccessResourceFailureException;

@Import(RoundTrips.class)
class ConsumerPollIT extends MessagingTest {

  private static final TopicPartition ONE = new TopicPartition(FACTS.name(), 0);

  @Autowired private RoundTrips trips;
  @Autowired private EventWork work;
  @Autowired private Traces traces;
  @Autowired private EventConsumer recorder;
  @Autowired private DeadLetterTopics dead;

  @Test
  void oneAndFiveHundredMessagesNeedTheSameRoundTrips() {
    relays.stop();
    int one = trips.during(() -> poll(records(freshKey(), 0, 1)));
    int many = trips.during(() -> poll(records(freshKey(), 0, 500)));

    assertThat(many).isEqualTo(one).isEqualTo(2);
  }

  @Test
  void onlyTheNewMessagesOfAPollTakeEffect() {
    String key = freshKey();
    List<ConsumerRecord<String, String>> all = records(key, 0, 500);

    poll(all.subList(200, 300));
    poll(all);
    poll(Stream.concat(all.stream(), all.stream()).toList());

    assertThat(effects.numbers("recorder", key))
        .hasSize(500)
        .doesNotHaveDuplicates()
        .startsWith(200);
  }

  @Test
  void aMessageHandledTwiceAtTheSameMomentTakesEffectOnce() {
    for (int round = 0; round < 20; round++) {
      String key = freshKey();
      List<Envelope> message =
          records(key, 0, 1).stream().map(record -> Envelope.read(record.value())).toList();
      Runnable handling = () -> work.process(recorder, LARKFIELD, message);

      CompletableFuture.allOf(
              CompletableFuture.runAsync(handling), CompletableFuture.runAsync(handling))
          .join();

      assertThat(effects.numbers("recorder", key)).containsExactly(0);
    }
  }

  @Test
  void oneBadMessageLeavesAloneAndTheOthersKeepTheirOrder() {
    String key = freshKey();
    int before = deadLetters();
    List<Message> messages = new ArrayList<>(numbered(key, 500));
    messages.set(250, message(key, 250, Integer.MAX_VALUE));

    publish(FACTS, messages);

    await().atMost(PATIENCE).until(() -> effects.numbers("recorder", key).size() == 499);
    assertThat(effects.numbers("recorder", key))
        .containsExactlyElementsOf(
            IntStream.range(0, 500).filter(number -> number != 250).boxed().toList());
    assertThat(deadLetters()).isEqualTo(before + 1);
  }

  @Test
  void aStrictConsumerStopsOnlyThePartitionOfThePoison() {
    String poisoned = freshKey();
    List<String> others = Stream.generate(MessagingTest::freshKey).limit(40).toList();

    UUID bad =
        publish(
                CHARGES,
                List.of(message(poisoned, 0, 0), message(poisoned, 1, 12), message(poisoned, 2, 0)))
            .get(1);
    publish(CHARGES, others.stream().map(key -> message(key, 5, 0)).toList());

    await().atMost(PATIENCE).until(() -> effects.tries(bad).size() > 6);
    assertThat(effects.numbers("ledger", poisoned)).containsExactly(0);
    assertThat(others.stream().filter(key -> effects.numbers("ledger", key).equals(List.of(5))))
        .hasSizeGreaterThan(20);

    await().atMost(PATIENCE).until(() -> effects.numbers("ledger", poisoned).size() == 3);
    assertThat(effects.numbers("ledger", poisoned)).containsExactly(0, 1, 2);
    await()
        .atMost(PATIENCE)
        .until(() -> others.stream().allMatch(key -> effects.numbers("ledger", key).size() == 1));
  }

  @Test
  void anOlderVersionThatComesLateIsIgnored() {
    String key = freshKey();
    String after = freshKey();

    publish(FACTS, List.of(message(key, 2, 0), message(key, 1, 0), message(after, 1, 0)));

    await().atMost(PATIENCE).until(() -> effects.numbers("recorder", key).size() == 2);
    await().atMost(PATIENCE).until(() -> effects.newest(after).equals(List.of(1)));
    await().atMost(PATIENCE).until(() -> effects.newest(key).equals(List.of(2)));
  }

  @Test
  void whatCannotBeReadAndWhatBelongsToNobodyGoToTheDeadLetters() {
    int before = deadLetters();
    String key = freshKey();
    ConsumerRecord<String, String> stranger =
        new ConsumerRecord<>(
            FACTS.name(), 0, 1, key, json(Uuid7.at(Instant.now()), UUID.randomUUID(), key, 1));
    ConsumerRecord<String, String> rubbish =
        new ConsumerRecord<>(FACTS.name(), 0, System.nanoTime(), key, "{\"id\":");

    Map<TopicPartition, OffsetAndMetadata> committed = poll(List.of(stranger, rubbish));

    assertThat(committed.get(ONE).offset()).isEqualTo(1);
    await()
        .atMost(PATIENCE)
        .until(
            () -> {
              poll(List.of(rubbish));
              return deadLetters() == before + 1;
            });

    PollListener twice = listener();
    await()
        .atMost(PATIENCE)
        .until(
            () -> {
              poll(twice, List.of(stranger));
              return deadLetters() == before + 2;
            });
    assertThat(dead.read(open()))
        .extracting(
            ConsumerRecord::key, letter -> DeadLetterTopics.headers(letter).get("cl-reason"))
        .contains(
            tuple(Envelope.read(stranger.value()).id().toString(), "TenantUnknown"),
            tuple("0-" + rubbish.offset(), "The message is not an envelope."));
  }

  @Test
  void aDatabaseOutageCostsNoMessageAndNoTry() {
    String key = freshKey();
    int before = deadLetters();
    List<UUID> events = publish(FACTS, numbered(key, 50));
    LocalServices.pausePostgres();
    await().pollDelay(Duration.ofSeconds(12)).atMost(Duration.ofSeconds(14)).until(() -> true);
    LocalServices.resumeAll();

    awaitSent(events, Duration.ofSeconds(40));
    await()
        .atMost(Duration.ofSeconds(40))
        .until(() -> effects.numbers("recorder", key).size() == 50);
    assertThat(deadLetters()).isEqualTo(before);
  }

  @Test
  void aStatementThatLosesItsConnectionWhileTheDatabaseAnswersIsNoOutage() {
    int before = deadLetters();
    AtomicInteger tries = new AtomicInteger();
    PollListener listener =
        new PollListener(
            losingItsConnection(tries),
            work,
            dead,
            List.of(Duration.ofMillis(10)),
            Duration.ofSeconds(1),
            traces);
    List<ConsumerRecord<String, String>> two = records(freshKey(), 0, 2);

    poll(listener, two);
    poll(listener, two);

    assertThat(deadLetters()).isEqualTo(before + 1);
    assertThat(tries).hasValue(4);
  }

  @Test
  void aConsumerWithLanesWorksOnSeveralKeysAtOnceAndKeepsTheOrderOfEach() {
    List<String> keys = Stream.generate(MessagingTest::freshKey).limit(4).toList();
    List<List<Envelope>> batches = new CopyOnWriteArrayList<>();
    AtomicInteger busy = new AtomicInteger();
    AtomicInteger busiest = new AtomicInteger();
    PollListener lanes =
        listenerOf(
            inLanes(
                events -> {
                  busiest.accumulateAndGet(busy.incrementAndGet(), Math::max);
                  batches.add(events);
                  effects.record("lanes", events);
                  pause();
                  busy.decrementAndGet();
                }));

    poll(lanes, mixed(keys, 480));

    for (String key : keys) {
      assertThat(effects.numbers("lanes", key)).hasSize(120).isSorted();
    }
    assertThat(batches)
        .hasSize(12)
        .allMatch(batch -> batch.size() <= 50)
        .allMatch(batch -> batch.stream().map(Envelope::key).distinct().count() == 1);
    assertThat(busiest).hasValue(3);
  }

  @Test
  void aFailureInOneLaneStopsThePartitionThereAndNothingCountsTwice() {
    List<String> keys = Stream.generate(MessagingTest::freshKey).limit(4).toList();
    AtomicBoolean isBroken = new AtomicBoolean(true);
    PollListener lanes =
        listenerOf(
            inLanes(
                events -> {
                  effects.record("lanes", events);
                  if (isBroken.get()
                      && events.stream()
                          .anyMatch(event -> event.as(Effects.Data.class).number() == 101)) {
                    throw new IllegalStateException("broken on purpose");
                  }
                }));
    List<ConsumerRecord<String, String>> all = mixed(keys, 200);

    Map<TopicPartition, OffsetAndMetadata> committed = poll(lanes, all);

    assertThat(committed.get(ONE).offset()).isEqualTo(101);
    assertThat(effects.numbers("lanes", keys.get(1))).hasSize(25).doesNotContain(101);
    isBroken.set(false);
    assertThat(poll(lanes, all.subList(101, 200)).get(ONE).offset()).isEqualTo(200);
    for (String key : keys) {
      assertThat(effects.numbers("lanes", key)).hasSize(50).isSorted();
    }
  }

  @Test
  void aBusyKeyIsTriedAgainAndNeverStopsAStrictConsumer() {
    String key = freshKey();
    AtomicInteger busyFor = new AtomicInteger(3);
    PollListener lanes =
        listenerOf(
            inLanes(
                events -> {
                  effects.record("lanes", events);
                  if (busyFor.getAndDecrement() > 0) {
                    throw new CannotAcquireLockException("the account is busy");
                  }
                }));

    assertThat(poll(lanes, records(key, 0, 10)).get(ONE).offset()).isEqualTo(10);
    assertThat(effects.numbers("lanes", key)).hasSize(10);

    busyFor.set(1000);
    for (int round = 0; round < 2; round++) {
      assertThat(poll(lanes, records(key, 10, 20)).get(ONE).offset()).isEqualTo(10);
    }
    assertThat(lanes.stoppedPartitions()).isZero();
    assertThat(effects.numbers("lanes", key)).hasSize(10);
  }

  private static List<ConsumerRecord<String, String>> mixed(List<String> keys, int count) {
    return IntStream.range(0, count)
        .mapToObj(number -> records(keys.get(number % keys.size()), number, number + 1).getFirst())
        .toList();
  }

  private static void pause() {
    try {
      Thread.sleep(100);
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
    }
  }

  private static EventConsumer inLanes(Consumer<List<Envelope>> work) {
    return new EventConsumer() {
      @Override
      public String name() {
        return "lanes";
      }

      @Override
      public List<String> topics() {
        return List.of(FACTS.name());
      }

      @Override
      public boolean strict() {
        return true;
      }

      @Override
      public int lanes() {
        return 3;
      }

      @Override
      public void handle(List<Envelope> events) {
        work.accept(events);
      }
    };
  }

  private static EventConsumer losingItsConnection(AtomicInteger tries) {
    return new EventConsumer() {
      @Override
      public String name() {
        return "recorder";
      }

      @Override
      public List<String> topics() {
        return List.of(FACTS.name());
      }

      @Override
      public void handle(List<Envelope> events) {
        tries.incrementAndGet();
        throw new DataAccessResourceFailureException(
            "an I/O error", new SQLException("the socket was closed", "08006"));
      }
    };
  }

  private int deadLetters() {
    return open().size();
  }

  private List<DeadLetterTopics.Open> open() {
    return dead.open(List.of(DeadLetterTopics.name(FACTS.name(), "recorder")));
  }

  private Map<TopicPartition, OffsetAndMetadata> poll(
      List<ConsumerRecord<String, String>> records) {
    return poll(listener(), records);
  }

  private PollListener listener() {
    return listenerOf(recorder);
  }

  private PollListener listenerOf(EventConsumer consumer) {
    return new PollListener(
        consumer, work, dead, List.of(Duration.ofMillis(10)), Duration.ofSeconds(1), traces);
  }

  private static Map<TopicPartition, OffsetAndMetadata> poll(
      PollListener listener, List<ConsumerRecord<String, String>> records) {
    MockConsumer<String, String> kafka = new MockConsumer<>("earliest");
    kafka.assign(List.of(ONE));
    kafka.updateBeginningOffsets(Map.of(ONE, 0L));
    listener.handle(records, kafka, (partition, delay) -> {});
    return kafka.committed(Set.of(ONE));
  }

  private static List<ConsumerRecord<String, String>> records(String key, int from, int to) {
    return IntStream.range(from, to)
        .mapToObj(
            number ->
                new ConsumerRecord<>(
                    FACTS.name(),
                    0,
                    number,
                    key,
                    json(Uuid7.at(Instant.now()), LARKFIELD, key, number)))
        .toList();
  }

  private static String json(UUID id, UUID tenant, String key, int number) {
    return """
    {"id":"%s","type":"fact.noted","schemaVersion":1,"tenantId":"%s","occurredAt":"2027-01-16T09:00:00Z",
     "key":"%s","data":{"number":%d,"failures":0},"added later":true}"""
        .formatted(id, tenant, key, number);
  }
}
