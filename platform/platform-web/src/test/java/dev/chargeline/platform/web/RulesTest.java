package dev.chargeline.platform.web;

import static dev.chargeline.platform.test.TestIdentity.LARKFIELD;

import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.test.LocalServices;
import dev.chargeline.platform.test.TestIdentity;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.web.servlet.client.RestTestClient;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@ContextConfiguration(initializers = LocalServices.class)
abstract class RulesTest {

  static final TestIdentity IDENTITY = LocalServices.identity();
  static final String SOMEBODY = "0197a000-0000-7000-8000-0000000000a1";

  @Autowired RestTestClient client;
  @Autowired RulesRows rows;

  static String administrator(UUID tenant, String person) {
    return IDENTITY.token(
        Map.of(
            "tenant_id", tenant.toString(), "roles", new String[] {"tenant-admin"}, "sub", person));
  }

  EntityExchangeResult<String> post(String key, String body) {
    return post(administrator(LARKFIELD, SOMEBODY), key, body);
  }

  EntityExchangeResult<String> post(String token, String key, String body) {
    return call(
        HttpMethod.POST,
        "/rules",
        token,
        body,
        headers -> {
          if (key != null) {
            headers.set("Idempotency-Key", key);
          }
        });
  }

  EntityExchangeResult<String> call(
      HttpMethod method, String path, String token, String body, Consumer<HttpHeaders> more) {
    return client
        .method(method)
        .uri(path)
        .headers(headers -> headers.setBearerAuth(token))
        .headers(more)
        .contentType(MediaType.APPLICATION_JSON)
        .body(body)
        .exchange()
        .expectBody(String.class)
        .returnResult();
  }

  long count(UUID tenant, String label) {
    return TenantContext.call(tenant, () -> rows.count(label));
  }

  static String label(String label) {
    return "{\"label\":\"" + label + "\"}";
  }

  static String fresh() {
    return UUID.randomUUID().toString();
  }
}
