package dev.chargeline.platform.messaging;

import static org.awaitility.Awaitility.await;

import dev.chargeline.platform.test.LocalServices;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = LocalServices.class)
abstract class MessagingTest {

  static final Duration PATIENCE = Duration.ofSeconds(20);

  @Autowired Outbox outbox;
  @Autowired Effects effects;
  @Autowired JdbcClient database;
  @Autowired Relays relays;
  @Autowired EventConsumers consumers;

  @AfterEach
  void bringEverythingBack() {
    LocalServices.resumeAll();
    relays.start();
  }

  void joinAgainAfterALongPause() {
    LocalServices.resumeAll();
    consumers.stop();
    consumers.start();
  }

  static String freshKey() {
    return UUID.randomUUID().toString();
  }

  List<UUID> publish(EventTopic topic, List<Message> messages) {
    return effects.inTenant(() -> outbox.publish(topic, messages));
  }

  List<UUID> enqueue(JobQueue queue, List<Message> messages) {
    return effects.inTenant(() -> outbox.enqueue(queue, messages));
  }

  long waiting(List<UUID> messages) {
    return database
        .sql("select count(*) from outbox_event where published_at is null and event_id = any(?)")
        .param(messages.toArray(UUID[]::new))
        .query(Long.class)
        .single();
  }

  void awaitSent(List<UUID> messages, Duration limit) {
    await().atMost(limit).until(() -> waiting(messages) == 0);
  }
}
