package dev.chargeline.platform.telemetry;

import static org.assertj.core.api.Assertions.assertThat;

import io.opentelemetry.sdk.trace.SdkTracerProvider;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

@SpringBootTest(
    webEnvironment = WebEnvironment.RANDOM_PORT,
    properties = {
      "spring.config.import=classpath:telemetry.yaml",
      "spring.application.name=shop",
      "TELEMETRY_ENABLED=true"
    })
@AutoConfigureRestTestClient
class CollectorAwayTest {

  private static final int PATIENCE = 10_000;
  private static final ServerSocket SILENT = silent();

  @Autowired private RestTestClient client;
  @Autowired private SdkTracerProvider tracing;

  @DynamicPropertySource
  static void collector(DynamicPropertyRegistry properties) {
    properties.add("TELEMETRY_ADDRESS", () -> "http://127.0.0.1:" + SILENT.getLocalPort());
  }

  @AfterAll
  static void close() throws IOException {
    SILENT.close();
  }

  @Test
  void requestsAreAnsweredWhileTheCollectorSaysNothing() throws IOException {
    client.get().uri("/pay/1").exchange().expectStatus().isOk();
    tracing.forceFlush();

    try (Socket export = SILENT.accept()) {
      export.setSoTimeout(PATIENCE);
      BufferedReader sent =
          new BufferedReader(
              new InputStreamReader(export.getInputStream(), StandardCharsets.UTF_8));
      assertThat(sent.readLine()).startsWith("POST /v1/traces");

      client.get().uri("/pay/2").exchange().expectStatus().isOk();
    }
  }

  private static ServerSocket silent() {
    try {
      ServerSocket socket = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
      socket.setSoTimeout(PATIENCE);
      return socket;
    } catch (IOException failed) {
      throw new IllegalStateException(failed);
    }
  }
}
