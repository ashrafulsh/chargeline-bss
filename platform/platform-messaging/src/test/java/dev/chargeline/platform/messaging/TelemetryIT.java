package dev.chargeline.platform.messaging;

import static dev.chargeline.platform.messaging.Effects.message;
import static dev.chargeline.platform.messaging.Effects.numbered;
import static dev.chargeline.platform.messaging.ProbeApplication.CHARGES;
import static dev.chargeline.platform.messaging.ProbeApplication.FACTS;
import static dev.chargeline.platform.messaging.ProbeApplication.WORK;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.chargeline.platform.test.LocalServices;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaAdmin;

class TelemetryIT extends MessagingTest {

  @Autowired private Telemetry telemetry;
  @Autowired private MeterRegistry metrics;
  @Autowired private KafkaAdmin kafkaAdmin;

  @AfterEach
  void startTheConsumers() {
    consumers.start();
  }

  @Test
  void whatWaitsForABrokerIsCountedAndItsAgeKnown() {
    relays.stop();
    awaitSentNothing();
    List<UUID> events = publish(FACTS, numbered(freshKey(), 3));
    enqueue(WORK, numbered(freshKey(), 2));
    database
        .sql(
            "update outbox_event set created_at = now() - interval '90 seconds' where event_id = ?")
        .param(events.getFirst())
        .update();

    telemetry.measure();

    assertThat(value("cl.outbox.pending", "destination", "kafka")).isEqualTo(3);
    assertThat(value("cl.outbox.pending", "destination", "rabbit")).isEqualTo(2);
    assertThat(value("cl.outbox.oldest", "destination", "kafka")).isBetween(89.0, 120.0);
    assertThat(value("cl.outbox.oldest", "destination", "rabbit")).isBetween(0.0, 30.0);

    relays.start();
    awaitSent(events, PATIENCE);
    awaitSentNothing();
    telemetry.measure();

    assertThat(value("cl.outbox.pending", "destination", "kafka")).isZero();
    assertThat(value("cl.outbox.oldest", "destination", "kafka")).isZero();
  }

  @Test
  void whatAConsumerHasNotReadIsItsLag() {
    awaitLag("recorder", 0);
    consumers.stop();
    awaitSent(publish(FACTS, numbered(freshKey(), 5)), PATIENCE);

    telemetry.measure();
    assertThat(value("cl.consumer.lag", "consumer", "recorder")).isEqualTo(5);
    assertThat(value("cl.consumer.lag", "consumer", "view")).isEqualTo(5);

    consumers.start();
    awaitLag("recorder", 0);
  }

  @Test
  void aPositionInATopicThatWasLostDoesNotHideWhatWaits() throws Exception {
    awaitLag("recorder", 0);
    consumers.stop();
    awaitSent(publish(FACTS, numbered(freshKey(), 5)), PATIENCE);
    try (Admin admin = Admin.create(kafkaAdmin.getConfigurationProperties())) {
      Map<TopicPartition, OffsetAndMetadata> old =
          IntStream.range(0, 12)
              .boxed()
              .collect(
                  Collectors.toMap(
                      partition -> new TopicPartition(FACTS.name(), partition),
                      partition -> new OffsetAndMetadata(1_000_000)));
      admin.alterConsumerGroupOffsets("commerce.recorder", old).all().get(10, TimeUnit.SECONDS);
    }

    telemetry.measure();
    assertThat(value("cl.consumer.lag", "consumer", "recorder")).isGreaterThanOrEqualTo(5);

    consumers.start();
    awaitLag("recorder", 0);
  }

  @Test
  void deadLettersAreCountedAndAStoppedStrictConsumerToo() {
    telemetry.measure();
    double events = value("cl.dead.letters", "consumer", "recorder");
    double jobs = value("cl.dead.letters", "consumer", WORK.name());
    assertThat(value("cl.dead.letters", "consumer", "ledger")).isZero();

    publish(CHARGES, List.of(message(freshKey(), 1, 8)));
    awaitValue("cl.dead.letters", "ledger", 1);
    assertThat(
            metrics.get("cl.dead.letters").tag("strict", "true").tag("consumer", "ledger").gauges())
        .hasSize(1);
    awaitValue("cl.dead.letters", "ledger", 0);

    publish(FACTS, List.of(message(freshKey(), 1, 10)));
    enqueue(WORK, List.of(message(freshKey(), 1, 4)));
    awaitValue("cl.dead.letters", "recorder", events + 1);
    awaitValue("cl.dead.letters", WORK.name(), jobs + 1);
  }

  @Test
  void aBrokerThatIsAwayHidesOnlyItsOwnNumbers() {
    LocalServices.pauseKafka();
    LocalServices.pauseRabbit();
    Instant before = Instant.now();

    telemetry.measure();

    assertThat(Duration.between(before, Instant.now())).isLessThan(Duration.ofSeconds(14));
    assertThat(metrics.find("cl.consumer.lag").gauges()).isEmpty();
    assertThat(value("cl.outbox.pending", "destination", "kafka")).isNotNegative();
    assertThat(value("cl.dead.letters", "consumer", "ledger")).isNotNegative();

    joinAgainAfterALongPause();
    awaitLag("recorder", 0);
  }

  private void awaitSentNothing() {
    await()
        .atMost(PATIENCE)
        .until(
            () -> {
              if (!relays.isRunning()) {
                database
                    .sql("update outbox_event set published_at = now() where published_at is null")
                    .update();
              }
              return database
                      .sql("select count(*) from outbox_event where published_at is null")
                      .query(Long.class)
                      .single()
                  == 0;
            });
  }

  private void awaitLag(String consumer, double expected) {
    awaitValue("cl.consumer.lag", consumer, expected);
  }

  private void awaitValue(String name, String consumer, double expected) {
    await()
        .atMost(PATIENCE)
        .until(
            () -> {
              telemetry.measure();
              Gauge gauge = metrics.find(name).tag("consumer", consumer).gauge();
              return gauge != null && gauge.value() == expected;
            });
  }

  private double value(String name, String tag, String value) {
    return metrics.get(name).tag(tag, value).gauge().value();
  }
}
