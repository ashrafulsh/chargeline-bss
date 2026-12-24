package dev.chargeline.platform.web;

import static dev.chargeline.platform.test.TestIdentity.LARKFIELD;
import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.platform.test.LocalServices;
import dev.chargeline.platform.test.TestIdentity;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.test.web.servlet.client.RestTestClient.ResponseSpec;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@ContextConfiguration(initializers = LocalServices.class)
class PermissionsIT {

  private static final TestIdentity IDENTITY = LocalServices.identity();

  @Autowired private RestTestClient client;
  @Autowired private MeterRegistry metrics;

  @Test
  void whoHoldsThePermissionEnters() {
    call(HttpMethod.POST, "/probe/guarded", "{}", IDENTITY.staff(LARKFIELD, "tenant-admin"))
        .expectStatus()
        .isOk();
    call(
            HttpMethod.POST,
            "/probe/guarded",
            "{}",
            IDENTITY.staff(LARKFIELD, "agent", "tenant-admin"))
        .expectStatus()
        .isOk();
    call(HttpMethod.GET, "/probe/guarded/1", "", IDENTITY.staff(LARKFIELD, "auditor"))
        .expectStatus()
        .isOk();
    call(HttpMethod.POST, "/probe/platform/guarded", "", IDENTITY.withoutTenant("platform-admin"))
        .expectStatus()
        .isOk();
  }

  @Test
  void theRefusalNamesThePermissionAndIsCounted() {
    double before = denied("user.manage");

    refused(
        call(HttpMethod.POST, "/probe/guarded", "{}", IDENTITY.staff(LARKFIELD, "agent")),
        "user.manage");

    assertThat(denied("user.manage")).isEqualTo(before + 1);
  }

  @Test
  void theRefusalComesBeforeTheBodyIsRead() {
    refused(
        call(HttpMethod.POST, "/probe/guarded", "{broken", IDENTITY.staff(LARKFIELD, "agent")),
        "user.manage");
  }

  @Test
  void aPermissionForOwnRowsDoesNotOpenTheRowsOfEverybody() {
    refused(
        call(HttpMethod.GET, "/probe/guarded/1", "", IDENTITY.staff(LARKFIELD, "customer")),
        "customer.read");
  }

  @Test
  void anEndpointThatAsksForThePartOpensToItAndKnowsWhoCame() {
    for (String role : List.of("customer", "partner-api", "agent")) {
      call(HttpMethod.GET, "/probe/open-for-a-part", "", IDENTITY.staff(LARKFIELD, role))
          .expectStatus()
          .isOk()
          .expectBody(String.class)
          .isEqualTo(role);
    }
    call(
            HttpMethod.GET,
            "/probe/open-for-a-part",
            "",
            IDENTITY.staff(LARKFIELD, "customer", "agent"))
        .expectStatus()
        .isOk()
        .expectBody(String.class)
        .isEqualTo("agent");
    refused(
        call(
            HttpMethod.GET,
            "/probe/open-for-a-part",
            "",
            IDENTITY.staff(LARKFIELD, "platform-admin")),
        "catalog.read");
  }

  @Test
  void rolesOfAnUnexpectedShapeOpenNothing() {
    for (Object roles : new Object[] {"tenant-admin-of-nothing", Map.of("tenant-admin", true)}) {
      refused(
          call(
              HttpMethod.POST,
              "/probe/guarded",
              "{}",
              IDENTITY.token(Map.of("tenant_id", LARKFIELD.toString(), "roles", roles))),
          "user.manage");
    }
    refused(
        call(
            HttpMethod.POST,
            "/probe/guarded",
            "{}",
            IDENTITY.token(Map.of("tenant_id", LARKFIELD.toString()))),
        "user.manage");
  }

  @Test
  void anEndpointThatNamesNoPermissionNeverRuns() {
    call(HttpMethod.GET, "/probe/unguarded", "", IDENTITY.staff(LARKFIELD, "tenant-admin"))
        .expectStatus()
        .is5xxServerError();
  }

  private double denied(String permission) {
    var counter = metrics.find("cl.authz.denied").tag("permission", permission).counter();
    return counter == null ? 0 : counter.count();
  }

  private ResponseSpec call(HttpMethod method, String path, String body, String token) {
    return client
        .method(method)
        .uri(path)
        .headers(headers -> headers.setBearerAuth(token))
        .contentType(MediaType.APPLICATION_JSON)
        .body(body)
        .exchange();
  }

  private static void refused(ResponseSpec answer, String permission) {
    answer
        .expectStatus()
        .isForbidden()
        .expectBody()
        .jsonPath("$.type")
        .isEqualTo("urn:chargeline:problem:access.denied")
        .jsonPath("$.permission")
        .isEqualTo(permission);
  }
}
