package dev.chargeline.commerce;

import static dev.chargeline.platform.test.TestIdentity.CLOSED;
import static dev.chargeline.platform.test.TestIdentity.QUILLON;

import dev.chargeline.platform.test.LocalServices;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.client.RestTestClient;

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
}
