package dev.chargeline.gateway;

import dev.chargeline.platform.test.LocalLogin;
import java.util.List;
import java.util.Map;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

final class KeycloakAdmin {

  private static final ParameterizedTypeReference<Map<String, Object>> OBJECT =
      new ParameterizedTypeReference<>() {};
  private static final ParameterizedTypeReference<List<Map<String, Object>>> LIST =
      new ParameterizedTypeReference<>() {};

  private final RestClient http;

  KeycloakAdmin() {
    Map<String, Object> login =
        RestClient.create(LocalLogin.keycloakAddress())
            .post()
            .uri("/realms/master/protocol/openid-connect/token")
            .contentType(MediaType.APPLICATION_FORM_URLENCODED)
            .body(
                MultiValueMap.fromSingleValue(
                    Map.of(
                        "grant_type", "password",
                        "client_id", "admin-cli",
                        "username", "admin",
                        "password", LocalLogin.adminPassword())))
            .retrieve()
            .body(OBJECT);
    http =
        RestClient.builder()
            .baseUrl(LocalLogin.keycloakAddress() + "/admin/realms/chargeline")
            .defaultHeaders(headers -> headers.setBearerAuth((String) login.get("access_token")))
            .build();
  }

  Map<String, Object> user(String username) {
    return http.get()
        .uri("/users?exact=true&username={username}", username)
        .retrieve()
        .body(LIST)
        .getFirst();
  }

  void enable(String username, boolean enabled) {
    http.put()
        .uri("/users/{id}", user(username).get("id"))
        .body(changed(user(username), "enabled", enabled))
        .retrieve()
        .toBodilessEntity();
  }

  void signOutEverywhere(String username) {
    http.post().uri("/users/{id}/logout", user(username).get("id")).retrieve().toBodilessEntity();
  }

  void tokensLast(int seconds) {
    http.put()
        .contentType(MediaType.APPLICATION_JSON)
        .body(Map.of("accessTokenLifespan", seconds))
        .retrieve()
        .toBodilessEntity();
  }

  void createClient(Map<String, Object> client) {
    http.post().uri("/clients").body(client).retrieve().toBodilessEntity();
  }

  private static Map<String, Object> changed(Map<String, Object> from, String field, Object to) {
    from.put(field, to);
    return from;
  }
}
