package dev.chargeline.platform.test;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.UseMainMethod;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.test.web.servlet.client.RestTestClient;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, useMainMethod = UseMainMethod.ALWAYS)
@AutoConfigureRestTestClient
public abstract class HealthContract {

  @Autowired private RestTestClient client;

  @ParameterizedTest
  @ValueSource(strings = {"liveness", "readiness"})
  void probeAnswersUp(String probe) {
    client
        .get()
        .uri("/actuator/health/" + probe)
        .exchange()
        .expectStatus()
        .isOk()
        .expectBody(String.class)
        .value(body -> assertThat(body).contains("\"status\":\"UP\""));
  }

  @ParameterizedTest
  @ValueSource(strings = {"env", "heapdump", "beans"})
  void sensitiveActuatorEndpointIsNotExposed(String endpoint) {
    client.get().uri("/actuator/" + endpoint).exchange().expectStatus().isNotFound();
  }
}
