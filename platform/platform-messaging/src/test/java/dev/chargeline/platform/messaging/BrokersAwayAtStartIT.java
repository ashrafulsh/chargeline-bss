package dev.chargeline.platform.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeout;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

@AutoConfigureRestTestClient
@TestPropertySource(
    properties = {
      "spring.kafka.bootstrap-servers=kafka.invalid:21011",
      "spring.rabbitmq.addresses=rabbitmq.invalid:21012"
    })
class BrokersAwayAtStartIT extends MessagingTest {

  @Autowired private RestTestClient client;
  @Autowired private KafkaAdmin kafkaAdmin;

  @Test
  void serviceStartsAndKeepsItsMessagesWhileNoBrokerHasAnAddress() {
    client.get().uri("/actuator/health/readiness").exchange().expectStatus().isOk();

    List<UUID> event = publish(ProbeApplication.FACTS, Effects.numbered(freshKey(), 1));
    List<UUID> job = enqueue(ProbeApplication.WORK, Effects.numbered(freshKey(), 1));

    assertThat(waiting(event)).isEqualTo(1);
    assertThat(waiting(job)).isEqualTo(1);
  }

  @Test
  void missingBrokerHoldsTheStartOnlyForSeconds() {
    assertTimeout(
        Duration.ofSeconds(15),
        () -> assertThrows(IllegalStateException.class, kafkaAdmin::initialize));
  }
}
