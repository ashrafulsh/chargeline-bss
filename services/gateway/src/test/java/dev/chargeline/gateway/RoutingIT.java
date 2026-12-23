package dev.chargeline.gateway;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

@SpringBootTest(
    webEnvironment = WebEnvironment.RANDOM_PORT,
    properties = "spring.http.clients.read-timeout=1s")
@AutoConfigureRestTestClient
class RoutingIT {

  private static final HttpServer COMMERCE = commerce();

  @Autowired private RestTestClient client;

  @DynamicPropertySource
  static void pointAtTheStub(DynamicPropertyRegistry settings) {
    settings.add("COMMERCE_ADDRESS", () -> "127.0.0.1:" + COMMERCE.getAddress().getPort());
  }

  @AfterAll
  static void stopTheStub() {
    COMMERCE.stop(0);
  }

  @Test
  void commercePathReachesCommerceUnchanged() {
    client
        .post()
        .uri("/api/commerce/v1/notices?from=console")
        .contentType(MediaType.APPLICATION_JSON)
        .body("{\"body\":\"hello\"}")
        .exchange()
        .expectStatus()
        .isCreated()
        .expectBody(String.class)
        .isEqualTo("POST /api/commerce/v1/notices?from=console {\"body\":\"hello\"}");
  }

  @ParameterizedTest
  @ValueSource(strings = {"/api/commerce/hangs-up", "/api/commerce/never-answers"})
  void silentServiceGivesAProblem(String path) {
    client
        .get()
        .uri(path)
        .exchange()
        .expectStatus()
        .isEqualTo(503)
        .expectHeader()
        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
        .expectBody()
        .jsonPath("$.type")
        .isEqualTo("urn:chargeline:problem:service-unavailable");
  }

  @ParameterizedTest
  @ValueSource(strings = {"/console", "/console/ops/dead-letters", "/care", "/care/invoices"})
  void pageAddressOpensTheApplicationAndIsCheckedForUpdates(String path) {
    client
        .get()
        .uri(path)
        .accept(MediaType.TEXT_HTML)
        .exchange()
        .expectStatus()
        .isOk()
        .expectHeader()
        .valueEquals("Cache-Control", "no-cache")
        .expectBody(String.class)
        .value(page -> assertThat(page).contains("page under test"));
  }

  @Test
  void hashedAssetIsKeptByTheBrowser() {
    client
        .get()
        .uri("/assets/app-1a2b.js")
        .exchange()
        .expectStatus()
        .isOk()
        .expectHeader()
        .valueEquals("Cache-Control", "max-age=31536000, public, immutable");
  }

  @ParameterizedTest
  @ValueSource(strings = {"/api/unknown", "/assets/absent.js", "/elsewhere"})
  void unknownAddressIsNotFound(String path) {
    client.get().uri(path).exchange().expectStatus().isNotFound();
  }

  @ParameterizedTest
  @ValueSource(strings = {"/elsewhere", "/dev/ui"})
  void unknownAddressTypedInABrowserShowsThePageNotFound(String path) {
    client
        .get()
        .uri(path)
        .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
        .exchange()
        .expectStatus()
        .isNotFound()
        .expectBody(String.class)
        .value(page -> assertThat(page).contains("page under test"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"/assets/absent.js", "/elsewhere"})
  void unknownAddressAskedByAProgramGivesAProblem(String path) {
    client
        .get()
        .uri(path)
        .header("Accept", "*/*")
        .exchange()
        .expectStatus()
        .isNotFound()
        .expectHeader()
        .contentType(MediaType.APPLICATION_PROBLEM_JSON);
  }

  private static HttpServer commerce() {
    try {
      HttpServer server =
          HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
      server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
      server.createContext("/", RoutingIT::echo);
      server.createContext("/api/commerce/hangs-up", HttpExchange::close);
      server.createContext("/api/commerce/never-answers", exchange -> {});
      server.start();
      return server;
    } catch (IOException noPort) {
      throw new IllegalStateException(noPort);
    }
  }

  private static void echo(HttpExchange exchange) throws IOException {
    String request = new String(exchange.getRequestBody().readAllBytes(), UTF_8);
    byte[] answer =
        (exchange.getRequestMethod() + " " + exchange.getRequestURI() + " " + request)
            .getBytes(UTF_8);
    exchange.getResponseHeaders().add("Content-Type", "text/plain");
    exchange.sendResponseHeaders(201, answer.length);
    exchange.getResponseBody().write(answer);
    exchange.close();
  }
}
