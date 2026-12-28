package dev.chargeline.gateway;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import dev.chargeline.platform.test.LocalKeycloak;
import dev.chargeline.platform.test.LocalLogin;
import dev.chargeline.platform.test.TestBrowser;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeAll;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(
    webEnvironment = WebEnvironment.DEFINED_PORT,
    properties = {
      "spring.http.clients.read-timeout=1s",
      "chargeline.gateway.hosts=localhost,host.docker.internal",
      "chargeline.gateway.logins-per-minute=1000"
    })
@ContextConfiguration(initializers = LocalLogin.class)
@AutoConfigureRestTestClient
abstract class GatewayTest {

  static final String GATEWAY = LocalKeycloak.gatewayAddress();

  @TestConfiguration
  static class Capture {
    @Bean
    InMemorySpanExporter captured() {
      return InMemorySpanExporter.create();
    }
  }

  @DynamicPropertySource
  static void pointAtTheStub(DynamicPropertyRegistry settings) {
    settings.add("COMMERCE_ADDRESS", StubCommerce::address);
    for (String service : List.of("charging", "mediation", "billing", "insight")) {
      settings.add(service.toUpperCase(Locale.ROOT) + "_ADDRESS", () -> stubNamed(service));
    }
  }

  private static String stubNamed(String service) {
    try {
      HttpServer stub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      stub.createContext(
          "/",
          call -> {
            long length = call.getRequestBody().transferTo(OutputStream.nullOutputStream());
            call.getResponseHeaders().add("X-Body-Length", Long.toString(length));
            byte[] answer = (service + " got " + call.getRequestURI()).getBytes(UTF_8);
            call.sendResponseHeaders(200, answer.length);
            call.getResponseBody().write(answer);
            call.close();
          });
      stub.start();
      return "127.0.0.1:" + stub.getAddress().getPort();
    } catch (IOException noPort) {
      throw new UncheckedIOException(noPort);
    }
  }

  @BeforeAll
  static void theGatewayRuns(@Autowired ApplicationContext started) {
    assertThat(started).isNotNull();
  }

  static void signedIn(TestBrowser browser, HttpHeaders headers) {
    headers.set(
        "Cookie",
        browser.cookies().entrySet().stream()
            .filter(cookie -> cookie.getKey().startsWith("__Host-cl-"))
            .map(cookie -> cookie.getKey() + "=" + cookie.getValue())
            .collect(Collectors.joining("; ")));
    headers.set("X-XSRF-TOKEN", browser.cookies().get("__Host-cl-csrf"));
  }
}
