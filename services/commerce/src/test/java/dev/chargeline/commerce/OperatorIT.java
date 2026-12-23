package dev.chargeline.commerce;

import static dev.chargeline.platform.test.TestIdentity.CLOSED;
import static dev.chargeline.platform.test.TestIdentity.QUILLON;
import static org.awaitility.Awaitility.await;

import dev.chargeline.platform.test.LocalServices;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.test.web.servlet.client.RestTestClient.ResponseSpec;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@ContextConfiguration(initializers = LocalServices.class)
class OperatorIT {

  private static final String PATH = "/api/commerce/v1/tenant";

  @Autowired private RestTestClient client;

  @Test
  void everyRoleReadsTheOwnOperatorOnly() {
    client
        .get()
        .uri(PATH + "?tenantId=0197a000-0000-7000-8000-00000000000a")
        .headers(
            headers -> headers.setBearerAuth(LocalServices.identity().staff(QUILLON, "customer")))
        .exchange()
        .expectStatus()
        .isOk()
        .expectBody()
        .json(
            """
            {"slug":"quillon","name":"Quillon","currency":"USD","zone":"America/New_York"}
            """,
            JsonCompareMode.STRICT);
  }

  @Test
  void aClosedOperatorIsNotRead() {
    client
        .get()
        .uri(PATH)
        .headers(headers -> headers.setBearerAuth(LocalServices.identity().staff(CLOSED, "agent")))
        .exchange()
        .expectStatus()
        .isForbidden();
  }

  @Test
  void databaseOutageGivesAProblemAndRecoversAlone() {
    LocalServices.pausePostgres();
    try {
      own()
          .expectStatus()
          .isEqualTo(503)
          .expectHeader()
          .contentType(MediaType.APPLICATION_PROBLEM_JSON)
          .expectBody()
          .jsonPath("$.type")
          .isEqualTo("urn:chargeline:problem:database-unavailable");
      probe("readiness").expectStatus().isEqualTo(503);
      probe("liveness").expectStatus().isOk();
    } finally {
      LocalServices.resumeAll();
    }
    await()
        .atMost(Duration.ofSeconds(40))
        .untilAsserted(() -> probe("readiness").expectStatus().isOk());
    own().expectStatus().isOk();
  }

  private ResponseSpec own() {
    return client
        .get()
        .uri(PATH)
        .headers(headers -> headers.setBearerAuth(LocalServices.identity().staff(QUILLON, "agent")))
        .exchange();
  }

  private ResponseSpec probe(String name) {
    return client.get().uri("/actuator/health/" + name).exchange();
  }
}
