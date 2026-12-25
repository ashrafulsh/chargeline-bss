package dev.chargeline.charging;

import dev.chargeline.platform.test.LocalServices;
import dev.chargeline.platform.test.TestCertificates;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

abstract class NetworkTest extends ChargingTest {

  record Reply(int status, String location, JsonNode body) {

    String cause() {
      return body.get("cause").asString();
    }
  }

  static final String SCOPE = "nchf-convergedcharging";
  static final String BASE = "/nchf-convergedcharging/v3/chargingdata";

  private static final TestCertificates CERTIFICATES = certificates();
  private static final int PORT = freePort();
  private static final Map<String, HttpClient> CLIENTS = new ConcurrentHashMap<>();

  String networkFunction;

  @DynamicPropertySource
  static void theNetworkPortIsOpen(DynamicPropertyRegistry settings) {
    settings.add("chargeline.nchf.enabled", () -> true);
    settings.add("chargeline.nchf.port", () -> PORT);
    settings.add("chargeline.nchf.key-store", CERTIFICATES::keyStore);
    settings.add("chargeline.nchf.trust-store", CERTIFICATES::trustStore);
    settings.add("chargeline.nchf.store-password", CERTIFICATES::password);
  }

  @BeforeEach
  void aNetworkFunction() {
    networkFunction = register(operator, TestCertificates.CLIENT, true);
  }

  static String register(UUID operator, String certificate, boolean filesToo) {
    String client = "nf-" + UUID.randomUUID();
    owner()
        .update(
            """
            insert into nf_registration
              (client_id, tenant_id, nf_name, node_functionality, cert_subject, notify_prefix, files_too)
            values (?, ?, 'Test SMF', 'SMF', ?, 'https://127.0.0.1:1/', ?)
            """,
            client,
            operator,
            "CN=" + certificate,
            filesToo);
    return client;
  }

  static String networkToken(String client) {
    return networkToken(Map.of("azp", client));
  }

  static String networkToken(Map<String, Object> changes) {
    Map<String, Object> claims =
        new java.util.HashMap<>(Map.of("aud", "chargeline-nchf", "scope", SCOPE));
    claims.putAll(changes);
    return LocalServices.identity().token(claims);
  }

  static ObjectNode report(int sequence) {
    ObjectNode report =
        JSON.createObjectNode()
            .put("invocationTimeStamp", "2027-01-05T10:00:00Z")
            .put("invocationSequenceNumber", sequence);
    report
        .putObject("nfConsumerIdentification")
        .put("nFName", "0197a000-0000-7000-8000-0000000000f1")
        .put("nodeFunctionality", "SMF");
    return report;
  }

  Reply send(String path, JsonNode report) {
    return send(TestCertificates.CLIENT, networkToken(networkFunction), path, report.toString());
  }

  static Reply send(String certificate, String token, String path, String body) {
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create("https://localhost:" + PORT + path))
            .timeout(Duration.ofSeconds(20))
            .header("Content-Type", "application/json")
            .POST(BodyPublishers.ofString(body));
    if (token != null) {
      request.header("Authorization", "Bearer " + token);
    }
    return send(certificate, request.build());
  }

  static Reply send(String certificate, HttpRequest request) {
    try {
      HttpResponse<String> answer =
          CLIENTS
              .computeIfAbsent(certificate, NetworkTest::client)
              .send(request, BodyHandlers.ofString());
      return new Reply(
          answer.statusCode(),
          answer.headers().firstValue("Location").orElse(null),
          answer.body().isEmpty() ? null : JSON.readTree(answer.body()));
    } catch (IOException failed) {
      throw new java.io.UncheckedIOException(failed);
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(stopped);
    }
  }

  static int port() {
    return PORT;
  }

  private static HttpClient client(String certificate) {
    try {
      return HttpClient.newBuilder()
          .sslContext(CERTIFICATES.contextOf(certificate.isEmpty() ? null : certificate))
          .connectTimeout(Duration.ofSeconds(5))
          .build();
    } catch (Exception failed) {
      throw new IllegalStateException(failed);
    }
  }

  private static TestCertificates certificates() {
    try {
      return new TestCertificates(Path.of("target", "network-certificates"));
    } catch (Exception failed) {
      throw new IllegalStateException(failed);
    }
  }

  private static int freePort() {
    try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
      return socket.getLocalPort();
    } catch (IOException failed) {
      throw new java.io.UncheckedIOException(failed);
    }
  }
}
