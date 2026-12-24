package dev.chargeline.commerce;

import static dev.chargeline.platform.test.TestIdentity.LARKFIELD;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.chargeline.platform.test.NoPersonalDataInLogs;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.json.JsonMapper;

class NoPersonalDataInLogsIT extends NoPersonalDataInLogs {

  private static final AtomicInteger NAMES_ECHOED = new AtomicInteger();

  private static HttpServer loginService;

  @BeforeAll
  static void start() throws IOException {
    loginService = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    loginService.createContext(
        "/realms/",
        exchange ->
            answer(
                exchange,
                200,
                "{\"access_token\":\"one\",\"token_type\":\"Bearer\",\"expires_in\":300}"));
    loginService.createContext("/", NoPersonalDataInLogsIT::knowOnlyAdministrators);
    loginService.start();
  }

  @DynamicPropertySource
  static void address(DynamicPropertyRegistry properties) {
    properties.add(
        "KEYCLOAK_ADDRESS", () -> "http://127.0.0.1:" + loginService.getAddress().getPort());
  }

  @AfterAll
  static void stop() {
    loginService.stop(0);
    assertThat(NAMES_ECHOED).hasPositiveValue();
  }

  private static void knowOnlyAdministrators(HttpExchange exchange) throws IOException {
    String path = exchange.getRequestURI().getPath();
    String asked = path.replaceAll(".*/users/?", "");
    if (path.endsWith("/role-mappings/realm")) {
      answer(exchange, 200, "[{\"id\":\"1\",\"name\":\"tenant-admin\"}]");
    } else if (exchange.getRequestMethod().equals("GET") && !asked.isEmpty()) {
      answer(
          exchange,
          200,
          JsonMapper.shared()
              .writeValueAsString(
                  Map.of(
                      "id",
                      asked,
                      "username",
                      "somebody",
                      "firstName",
                      "Some",
                      "lastName",
                      "Body",
                      "enabled",
                      true,
                      "createdTimestamp",
                      0,
                      "totp",
                      true,
                      "requiredActions",
                      List.of(),
                      "attributes",
                      Map.of("tenant_id", List.of(LARKFIELD.toString())))));
    } else {
      breakWithTheRequest(exchange);
    }
  }

  private static void breakWithTheRequest(HttpExchange exchange) throws IOException {
    String sent = new String(exchange.getRequestBody().readAllBytes(), UTF_8);
    if (sent.contains("firstName")) {
      NAMES_ECHOED.incrementAndGet();
    }
    answer(exchange, 500, sent);
  }

  private static void answer(HttpExchange exchange, int status, String body) throws IOException {
    byte[] bytes = body.getBytes(UTF_8);
    exchange.getResponseHeaders().add("Content-Type", "application/json");
    exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
    exchange.getResponseBody().write(bytes);
    exchange.close();
  }
}
