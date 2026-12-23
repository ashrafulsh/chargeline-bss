package dev.chargeline.platform.web;

import static dev.chargeline.platform.test.TestIdentity.LARKFIELD;

import dev.chargeline.platform.test.LocalServices;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.client.RestTestClient;

@SpringBootTest(
    webEnvironment = WebEnvironment.RANDOM_PORT,
    properties = "chargeline.identity.keys=http://127.0.0.1:1/keys")
@AutoConfigureRestTestClient
@ContextConfiguration(initializers = LocalServices.class)
class KeysAwayIT {

  @Autowired private RestTestClient client;

  @Test
  void tokenThatNobodyCanCheckIsNotAFaultOfTheService() {
    client
        .get()
        .uri("/probe/token")
        .headers(
            headers -> headers.setBearerAuth(LocalServices.identity().staff(LARKFIELD, "agent")))
        .exchange()
        .expectStatus()
        .isEqualTo(503)
        .expectHeader()
        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
        .expectBody()
        .jsonPath("$.type")
        .isEqualTo("urn:chargeline:problem:login.unavailable");
  }
}
