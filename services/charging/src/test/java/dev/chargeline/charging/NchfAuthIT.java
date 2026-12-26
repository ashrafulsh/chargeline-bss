package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.chargeline.platform.test.LocalServices;
import dev.chargeline.platform.test.TestCertificates;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.net.ssl.SSLException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import tools.jackson.databind.node.ObjectNode;

class NchfAuthIT extends NetworkTest {

  @Test
  void aRegisteredClientIsHeard() {
    Reply reply = send(BASE, stranger());

    assertThat(reply.status()).isEqualTo(404);
    assertThat(reply.cause()).isEqualTo("USER_UNKNOWN");
  }

  @ParameterizedTest
  @ValueSource(strings = {"", TestCertificates.STRANGER, TestCertificates.EXPIRED_CLIENT})
  void withoutAGoodCertificateThereIsNoConnection(String certificate) {
    assertThatThrownBy(
            () -> send(certificate, networkToken(networkFunction), BASE, stranger().toString()))
        .hasRootCauseInstanceOf(SSLException.class);
  }

  @Test
  void theCertificateOfAnotherClientIsRefused() {
    Reply reply =
        send(
            TestCertificates.OTHER_CLIENT,
            networkToken(networkFunction),
            BASE,
            stranger().toString());

    assertThat(reply.status()).isEqualTo(403);
  }

  @Test
  void onlyATokenOfTheNetworkOpensThePort() {
    for (String token :
        java.util.Arrays.asList(
            null,
            "rubbish",
            LocalServices.identity().staff(operator, "tenant-admin"),
            LocalServices.identity().withoutTenant("svc-commerce"),
            networkToken(Map.of("azp", networkFunction, "exp", 1_700_000_000L)),
            LocalServices.identity()
                .signedByAStranger(
                    Map.of("aud", "chargeline-nchf", "scope", SCOPE, "azp", networkFunction)))) {
      Reply reply = send(TestCertificates.CLIENT, token, BASE, stranger().toString());

      assertThat(reply.status()).as(token).isEqualTo(401);
    }
  }

  @Test
  void aTokenOfTheNetworkOpensNothingElse() {
    client
        .get()
        .uri("/api/charging/v1/accounts/" + UUID.randomUUID() + "/balances")
        .headers(headers -> headers.setBearerAuth(networkToken(networkFunction)))
        .exchange()
        .expectStatus()
        .isUnauthorized();
  }

  @Test
  void theScopeAndTheRegistrationAreBothNeeded() {
    String blocked = register(operator, TestCertificates.CLIENT, true);
    owner().update("update nf_registration set state = 'BLOCKED' where client_id = ?", blocked);
    String closed = register(UUID.randomUUID(), TestCertificates.CLIENT, true);

    for (Map<String, Object> claims :
        List.<Map<String, Object>>of(
            Map.of("azp", networkFunction, "scope", "openid"),
            Map.of("azp", networkFunction, "scope", SCOPE + "-other"),
            Map.of("azp", "nobody"),
            Map.of("azp", blocked),
            Map.of("azp", closed),
            Map.of("client", networkFunction))) {
      Reply reply =
          send(TestCertificates.CLIENT, networkToken(claims), BASE, stranger().toString());

      assertThat(reply.status()).as(claims.toString()).isEqualTo(403);
    }
  }

  @Test
  void aNamedOperatorMustBeTheRegisteredOne() {
    assertThat(send(BASE, stranger().put("tenantIdentifier", slug())).status()).isEqualTo(404);
    assertThat(send(BASE, stranger().put("tenantIdentifier", "larkfield")).status()).isEqualTo(403);
  }

  @Test
  void eachPortHasItsOwnPaths() {
    for (String path :
        List.of("/actuator/health", "/", "/error", BASE + "/../../../actuator/health")) {
      assertThat(send(TestCertificates.CLIENT, networkToken(networkFunction), path, "{}").status())
          .as(path)
          .isIn(400, 404);
    }
    for (String token :
        List.of(networkToken(networkFunction), service(), person("nadia.agent", "agent"))) {
      client
          .post()
          .uri(BASE)
          .headers(headers -> headers.setBearerAuth(token))
          .contentType(MediaType.APPLICATION_JSON)
          .body(stranger().toString())
          .exchange()
          .expectStatus()
          .value(status -> assertThat(status).isIn(401, 404));
    }
  }

  @Test
  void whatAProxyWouldSayChangesNothing() {
    HttpRequest request =
        HttpRequest.newBuilder(URI.create("https://localhost:" + port() + BASE))
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer " + networkToken(networkFunction))
            .header("X-Forwarded-Port", "21002")
            .header("X-Forwarded-Proto", "http")
            .header("X-Forwarded-For", "10.0.0.1")
            .POST(BodyPublishers.ofString(stranger().toString()))
            .build();

    assertThat(send(TestCertificates.CLIENT, request).cause()).isEqualTo("USER_UNKNOWN");
  }

  private static ObjectNode stranger() {
    return report(1).put("subscriberIdentifier", "imsi-999700999999999");
  }

  private String slug() {
    return "t" + operator.toString().substring(0, 13);
  }

  private static String service() {
    return LocalServices.identity().withoutTenant("svc-commerce");
  }

  private String person(String name, String role) {
    return LocalServices.identity()
        .token(
            Map.of(
                "tenant_id",
                operator.toString(),
                "roles",
                List.of(role),
                "preferred_username",
                name));
  }
}
