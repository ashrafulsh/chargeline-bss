package dev.chargeline.platform.messaging;

import static dev.chargeline.platform.messaging.Effects.message;
import static dev.chargeline.platform.messaging.Effects.numbered;
import static dev.chargeline.platform.messaging.ProbeApplication.FACTS;
import static dev.chargeline.platform.messaging.ProbeApplication.LOST;
import static dev.chargeline.platform.messaging.ProbeApplication.WORK;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import dev.chargeline.platform.test.LocalServices;
import dev.chargeline.platform.test.RoundTrips;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import javax.sql.DataSource;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AlterConfigOp;
import org.apache.kafka.clients.admin.Config;
import org.apache.kafka.clients.admin.ConfigEntry;
import org.apache.kafka.common.config.ConfigResource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaAdmin;

class RelayIT extends MessagingTest {

  @Autowired private DataSource dataSource;
  @Autowired private KafkaBroker kafka;
  @Autowired private KafkaAdmin kafkaAdmin;

  @Test
  void aRelayThatDiesBetweenSendAndMarkSendsAgainAndTheEffectStaysOne() throws SQLException {
    relays.stop();
    String key = freshKey();
    List<UUID> events = publish(FACTS, numbered(key, 100));
    Broker dies =
        broker(
            rows -> {
              assertThat(kafka.send(rows)).hasSize(rows.size());
              throw new IllegalStateException("killed after the send");
            });

    try (Connection connection = dataSource.getConnection()) {
      assertThatThrownBy(() -> new Relay(dataSource::getConnection, dies).relayOnce(connection))
          .hasMessage("killed after the send");
    }
    assertThat(waiting(events)).isEqualTo(100);
    relays.start();

    awaitSent(events, PATIENCE);
    await().atMost(PATIENCE).until(() -> effects.numbers("recorder", key).size() >= 100);
    await()
        .during(Duration.ofSeconds(2))
        .atMost(PATIENCE)
        .until(() -> effects.numbers("recorder", key).size() == 100);
    assertThat(effects.numbers("recorder", key))
        .containsExactlyElementsOf(IntStream.range(0, 100).boxed().toList());
  }

  @Test
  void rabbitAwayDoesNotHoldKafkaBack() {
    LocalServices.pauseRabbit();
    List<UUID> jobs = enqueue(WORK, numbered(freshKey(), 2000));
    List<UUID> events = publish(FACTS, numbered(freshKey(), 100));

    awaitSent(events, Duration.ofSeconds(2));

    assertThat(waiting(jobs)).isEqualTo(2000);
    LocalServices.resumeAll();
    awaitSent(jobs, Duration.ofSeconds(60));
  }

  @Test
  void kafkaAwayDoesNotHoldRabbitBack() {
    LocalServices.pauseKafka();
    List<UUID> events = publish(FACTS, numbered(freshKey(), 2000));
    List<UUID> jobs = enqueue(WORK, numbered(freshKey(), 100));

    awaitSent(jobs, Duration.ofSeconds(2));

    assertThat(waiting(events)).isEqualTo(2000);
    LocalServices.resumeAll();
    awaitSent(events, Duration.ofSeconds(60));
  }

  @Test
  void aHeldRowDoesNotStopTheRowsBehindIt() {
    relays.stop();
    List<UUID> held = publish(FACTS, numbered(freshKey(), 1));
    database
        .sql("update outbox_event set held = true where event_id = ?")
        .param(held.getFirst())
        .update();
    List<UUID> later = publish(FACTS, numbered(freshKey(), 5));
    relays.start();

    awaitSent(later, PATIENCE);

    assertThat(waiting(held)).isOne();
    database
        .sql("update outbox_event set held = false where event_id = ?")
        .param(held.getFirst())
        .update();
  }

  @Test
  void oneRowAndAFullBatchNeedTheSameRoundTrips() throws SQLException {
    relays.stop();
    awaitSent(List.of(), PATIENCE);
    List<Integer> waits = new ArrayList<>();
    Broker counted =
        broker(
            rows -> {
              waits.add(rows.size());
              return kafka.send(rows);
            });
    RoundTrips trips = new RoundTrips();
    Relay relay = new Relay(dataSource::getConnection, counted);
    try (Connection connection = trips.watching(dataSource).getConnection()) {
      publish(FACTS, numbered(freshKey(), 1));
      int one = trips.during(() -> relay.relayOnce(connection));
      publish(FACTS, numbered(freshKey(), 500));
      int full = trips.during(() -> relay.relayOnce(connection));

      assertThat(waits).containsExactly(1, 500);
      assertThat(full).isEqualTo(one).isEqualTo(2);
    }
  }

  @Test
  void largeRowsAreNotReadAllAtOnce() throws SQLException {
    relays.stop();
    List<UUID> events =
        publish(
            FACTS,
            IntStream.range(0, 100)
                .mapToObj(
                    number ->
                        new Message(
                            freshKey(), "fact.noted", 1, Map.of("text", "x".repeat(200 * 1024))))
                .toList());
    List<UUID> sent = new ArrayList<>();
    List<Integer> sizes = new ArrayList<>();
    Broker accepts =
        broker(
            rows -> {
              rows.forEach(row -> sent.add(row.eventId()));
              sizes.add(rows.stream().mapToInt(row -> row.body().length()).sum());
              return rows.stream().map(Broker.Row::id).collect(Collectors.toSet());
            });

    try (Connection connection = dataSource.getConnection()) {
      Relay relay = new Relay(dataSource::getConnection, accepts);
      while (relay.relayOnce(connection) == Relay.Outcome.BUSY) {
        assertThat(sizes).hasSizeLessThan(100);
      }
    }

    assertThat(sent).containsSubsequence(events);
    assertThat(sizes).allMatch(size -> size < 9 * 1024 * 1024);
  }

  @Test
  void onlyOneInstanceSends() throws SQLException {
    try (Connection other = dataSource.getConnection()) {
      Relay second = new Relay(dataSource::getConnection, kafka);
      await().atMost(PATIENCE).until(() -> !second.takesTheLead(other));
    }
  }

  @Test
  void aTopicThatWasLostIsMadeAgain() {
    LocalServices.deleteTopic(kafkaAdmin, LOST.name());

    awaitSent(publish(LOST, List.of(message(freshKey(), 1, 0))), Duration.ofSeconds(40));
  }

  @Test
  void aTopicOfAnEarlierReleaseGetsTheSettingsOfThisOne() throws Exception {
    ConfigResource facts = new ConfigResource(ConfigResource.Type.TOPIC, FACTS.name());
    try (Admin admin = Admin.create(kafkaAdmin.getConfigurationProperties())) {
      admin
          .incrementalAlterConfigs(
              Map.of(facts, List.of(set("cleanup.policy", "compact"), set("retention.ms", "1"))))
          .all()
          .get();

      kafkaAdmin.initialize();

      await()
          .atMost(PATIENCE)
          .untilAsserted(
              () -> {
                Config now = admin.describeConfigs(List.of(facts)).all().get().get(facts);
                assertThat(now.get("cleanup.policy").value()).isEqualTo("delete");
                assertThat(now.get("retention.ms").value()).isEqualTo("86400000");
              });
    }
  }

  private static AlterConfigOp set(String name, String value) {
    return new AlterConfigOp(new ConfigEntry(name, value), AlterConfigOp.OpType.SET);
  }

  private interface Sending {
    Set<Long> send(List<Broker.Row> rows);
  }

  private static Broker broker(Sending sending) {
    return new Broker() {
      @Override
      public String destination() {
        return "kafka";
      }

      @Override
      public Set<Long> send(List<Row> rows) {
        return sending.send(rows);
      }

      @Override
      public void repair() {}
    };
  }
}
