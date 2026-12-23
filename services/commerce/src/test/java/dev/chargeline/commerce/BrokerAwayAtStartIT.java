package dev.chargeline.commerce;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeout;

import dev.chargeline.platform.test.LocalServices;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.MediaType;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.client.RestTestClient;

@SpringBootTest(
    webEnvironment = WebEnvironment.RANDOM_PORT,
    properties = "spring.kafka.bootstrap-servers=kafka.invalid:21011")
@AutoConfigureRestTestClient
@ContextConfiguration(initializers = LocalServices.class)
class BrokerAwayAtStartIT {

  @Autowired private RestTestClient client;
  @Autowired private KafkaAdmin kafkaAdmin;

  @Test
  void serviceStartsAndStoresNoticesWhileTheBrokerHasNoAddress() {
    client.get().uri("/actuator/health/readiness").exchange().expectStatus().isOk();
    client
        .post()
        .uri("/api/commerce/v1/notices")
        .contentType(MediaType.APPLICATION_JSON)
        .body(Map.of("body", "Sent before the broker was there"))
        .exchange()
        .expectStatus()
        .isCreated();
  }

  @Test
  void missingBrokerHoldsTheStartOnlyForSeconds() {
    assertTimeout(
        Duration.ofSeconds(15),
        () -> assertThrows(IllegalStateException.class, kafkaAdmin::initialize));
  }
}
