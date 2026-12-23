package dev.chargeline.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.chargeline.platform.test.TestCertificates;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import javax.net.ssl.SSLException;
import org.apache.catalina.connector.Connector;
import org.apache.catalina.startup.Tomcat;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.tomcat.TomcatWebServer;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class NetworkPortSpikeIT {

  private static final Path RESULTS = Path.of("target", "spikes", "s2");

  private static TestCertificates certificates;
  private static ConfigurableApplicationContext application;
  private static int networkPort;
  private static int consolePort;

  @BeforeAll
  static void start() throws Exception {
    certificates = new TestCertificates(RESULTS.resolve("certificates"));
    networkPort = freePort();
    application =
        new SpringApplicationBuilder(NetworkPortApp.class)
            .run(
                "--spring.config.name=network-port",
                "--server.port=0",
                "--server.address=127.0.0.1",
                "--spring.threads.virtual.enabled=true",
                "--server.tomcat.connection-timeout=3s",
                "--network.port=" + networkPort,
                "--network.key-store=" + certificates.keyStore(),
                "--network.trust-store=" + certificates.trustStore(),
                "--network.password=" + certificates.password());
    consolePort = ((WebServerApplicationContext) application).getWebServer().getPort();
  }

  @AfterAll
  static void stop() {
    application.close();
  }

  @Test
  void clientWithACertificateIsAnsweredOverHttp2() throws Exception {
    HttpResponse<Void> answer =
        get(TestCertificates.CLIENT, "https://localhost:" + networkPort + "/spike/ping");

    assertThat(answer.statusCode()).isEqualTo(200);
    assertThat(answer.version()).isEqualTo(HttpClient.Version.HTTP_2);
  }

  @ParameterizedTest
  @CsvSource({
    ", certificate_required",
    TestCertificates.STRANGER + ", certificate_unknown",
    TestCertificates.EXPIRED_CLIENT + ", certificate_unknown"
  })
  void anyoneElseFailsInTheHandshake(String client, String alert) {
    assertThatThrownBy(() -> get(client, "https://localhost:" + networkPort + "/spike/ping"))
        .isInstanceOf(SSLException.class)
        .hasStackTraceContaining("fatal alert: " + alert);
  }

  @Test
  void plainTextOnTheNetworkPortReachesNoHandler() throws Exception {
    try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), networkPort)) {
      socket.setSoTimeout(5_000);
      socket
          .getOutputStream()
          .write(
              "GET /spike/ping HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n"
                  .getBytes(StandardCharsets.US_ASCII));

      assertThat(new String(socket.getInputStream().readAllBytes(), StandardCharsets.US_ASCII))
          .doesNotContain("200");
    }
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "/actuator/health",
        "/",
        "/spike/../actuator/health",
        "/spike/..;/actuator/health",
        "/spike/%2e%2e/actuator/health"
      })
  void consolePathsAreNotOnTheNetworkPort(String path) throws Exception {
    assertThat(get(TestCertificates.CLIENT, "https://localhost:" + networkPort + path).statusCode())
        .isIn(400, 404);
  }

  @ParameterizedTest
  @ValueSource(strings = {"/spike/ping", "//spike/ping", "/x/../spike/ping", "/spike;a=b/ping"})
  void networkPathsAreNotOnTheConsolePort(String path) throws Exception {
    assertThat(get(null, "http://localhost:" + consolePort + path).statusCode()).isIn(400, 404);
    assertThat(get(null, "http://localhost:" + consolePort + "/actuator/health").statusCode())
        .isEqualTo(200);
  }

  @Test
  void serverSettingsDoNotReachTheNetworkPort() {
    Map<Integer, Object> timeouts =
        Arrays.stream(tomcat().getService().findConnectors())
            .collect(
                Collectors.toMap(
                    Connector::getLocalPort,
                    connector -> connector.getProperty("connectionTimeout")));

    assertThat(timeouts.get(consolePort)).isEqualTo(3_000);
    assertThat(timeouts.get(networkPort)).isNotEqualTo(3_000);
  }

  @Tag("measured")
  @RepeatedTest(3)
  void emptyHandlerAnswersWithin20MillisecondsAt700PerSecond(RepetitionInfo run) throws Exception {
    assertThat(k6("run-" + run.getCurrentRepetition(), TestCertificates.CLIENT)).isZero();
  }

  @Tag("measured")
  @Test
  void loadClientWithAStrangeCertificateGetsNothing() throws Exception {
    assertThat(k6("control-stranger", TestCertificates.STRANGER)).isEqualTo(99);

    JsonNode checks =
        JsonMapper.shared()
            .readTree(Files.readString(RESULTS.resolve("control-stranger.json")))
            .at("/metrics/checks");
    assertThat(checks.get("passes").asLong()).isZero();
    assertThat(checks.get("fails").asLong()).isPositive();
  }

  private static Tomcat tomcat() {
    return ((TomcatWebServer) ((WebServerApplicationContext) application).getWebServer())
        .getTomcat();
  }

  private static int k6(String name, String client) throws Exception {
    Path script = Files.createTempFile("network-port", ".js");
    Files.write(script, new ClassPathResource("spike/network-port.js").getContentAsByteArray());
    ProcessBuilder k6 =
        new ProcessBuilder(
                "/usr/bin/k6",
                "run",
                "--quiet",
                "--summary-export",
                RESULTS.resolve(name + ".json").toAbsolutePath().toString(),
                script.toString())
            .redirectErrorStream(true)
            .redirectOutput(RESULTS.resolve(name + ".log").toFile());
    k6.environment().put("SSL_CERT_FILE", certificates.authorityFile().toString());
    k6.environment().put("CERTIFICATE", certificates.certificateFile(client).toString());
    k6.environment().put("KEY", certificates.keyFile(client).toString());
    k6.environment().put("URL", "https://localhost:" + networkPort + "/spike/ping");
    k6.environment().put("K6_NO_USAGE_REPORT", "true");
    String before = Files.readString(Path.of("/proc/loadavg")).strip();
    Process process = k6.start();
    try {
      assertThat(process.waitFor(150, TimeUnit.SECONDS)).isTrue();
      Files.writeString(
          RESULTS.resolve(name + "-machine-load.txt"),
          "before " + before + "\nafter " + Files.readString(Path.of("/proc/loadavg")));
      return process.exitValue();
    } finally {
      process.destroyForcibly();
      Files.delete(script);
    }
  }

  private static HttpResponse<Void> get(String client, String url) throws Exception {
    try (HttpClient http =
        HttpClient.newBuilder()
            .sslContext(certificates.contextOf(client))
            .connectTimeout(Duration.ofSeconds(5))
            .build()) {
      return http.send(
          HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(5)).build(),
          BodyHandlers.discarding());
    }
  }

  private static int freePort() throws IOException {
    try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
      return socket.getLocalPort();
    }
  }
}
