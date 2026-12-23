package dev.chargeline.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.platform.test.KeycloakAdmin;
import dev.chargeline.platform.test.LocalKeycloak;
import dev.chargeline.platform.test.TestIdentity;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

class ProfileAttributeIT extends GatewayTest {

  @Test
  void personCannotMoveThemselvesToAnotherOperator() {
    KeycloakAdmin admin = new KeycloakAdmin();
    admin.createClient(
        Map.of(
            "clientId", "account-probe",
            "publicClient", true,
            "directAccessGrantsEnabled", true));
    RestClient keycloak = RestClient.create(LocalKeycloak.issuer());
    String token = Staff.tokenFor(keycloak, "account-probe", "emil.orders");

    HttpStatusCode answer =
        keycloak
            .post()
            .uri("/account/")
            .headers(headers -> headers.setBearerAuth(token))
            .contentType(MediaType.APPLICATION_JSON)
            .accept(MediaType.APPLICATION_JSON)
            .body(
                Map.of(
                    "username",
                    "emil.orders",
                    "firstName",
                    "Changed",
                    "lastName",
                    "Dorn",
                    "attributes",
                    Map.of(
                        "tenant_id", List.of(TestIdentity.QUILLON.toString()),
                        "customer_id", List.of(TestIdentity.QUILLON.toString()))))
            .exchange((request, response) -> response.getStatusCode());

    Map<String, Object> stored = admin.user("emil.orders");
    assertThat(answer.is2xxSuccessful() || answer.value() == 400).isTrue();
    assertThat(stored.get("attributes"))
        .isEqualTo(Map.of("tenant_id", List.of(TestIdentity.LARKFIELD.toString())));

    HttpStatusCode ownName =
        keycloak
            .post()
            .uri("/account/")
            .headers(headers -> headers.setBearerAuth(token))
            .contentType(MediaType.APPLICATION_JSON)
            .body(Map.of("username", "emil.orders", "firstName", "Emilio", "lastName", "Dorn"))
            .exchange((request, response) -> response.getStatusCode());
    assertThat(ownName.is2xxSuccessful()).isTrue();
    assertThat(admin.user("emil.orders").get("firstName")).isEqualTo("Emilio");
    assertThat(admin.user("emil.orders").get("attributes"))
        .isEqualTo(Map.of("tenant_id", List.of(TestIdentity.LARKFIELD.toString())));
  }
}
