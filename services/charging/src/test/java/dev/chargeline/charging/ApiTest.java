package dev.chargeline.charging;

import dev.chargeline.platform.test.LocalServices;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import tools.jackson.databind.JsonNode;

abstract class ApiTest extends ChargingTest {

  record Answer(int status, JsonNode body) {

    String problem() {
      return body.get("type").asString().replace("urn:chargeline:problem:", "");
    }

    String text(String field) {
      return body.get(field).asString();
    }
  }

  static final String API = "/api/charging/v1";

  String person(String name, String role) {
    return LocalServices.identity()
        .token(
            Map.of(
                "tenant_id",
                operator.toString(),
                "roles",
                java.util.List.of(role),
                "preferred_username",
                name));
  }

  String customerOf(UUID account) {
    return LocalServices.identity()
        .token(
            Map.of(
                "tenant_id",
                operator.toString(),
                "roles",
                java.util.List.of("customer"),
                "customer_id",
                new UUID(account.getMostSignificantBits(), 0).toString()));
  }

  Answer get(String token, String path) {
    return call(token, HttpMethod.GET, path, null);
  }

  Answer post(String token, String path, Object body) {
    return call(token, HttpMethod.POST, path, body);
  }

  Answer purchase(UUID item, UUID account, UUID line, UUID offer) {
    return post(
        service("svc-commerce"),
        "/internal/" + operator + "/purchases",
        Map.of(
            "orderItemId",
            item,
            "accountId",
            account,
            "subscriptionId",
            line,
            "offeringVersionId",
            offer));
  }

  Answer cancel(UUID item, UUID account, UUID line) {
    return post(
        service("svc-commerce"),
        "/internal/" + operator + "/purchases/" + item + "/cancel",
        Map.of("accountId", account, "subscriptionId", line));
  }

  static String service(String role) {
    return LocalServices.identity().withoutTenant(role);
  }

  private Answer call(String token, HttpMethod method, String path, Object body) {
    var request =
        client
            .method(method)
            .uri(path)
            .headers(
                headers -> {
                  headers.setBearerAuth(token);
                  headers.set("Idempotency-Key", UUID.randomUUID().toString());
                });
    if (body != null) {
      request.contentType(MediaType.APPLICATION_JSON).body(JSON.writeValueAsString(body));
    }
    var answer = request.exchange().expectBody(byte[].class).returnResult();
    byte[] content = answer.getResponseBody();
    return new Answer(answer.getStatus().value(), content == null ? null : JSON.readTree(content));
  }
}
