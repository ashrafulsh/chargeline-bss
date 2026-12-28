package dev.chargeline.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.platform.test.TestBrowser;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;

class RequestLimitsIT extends GatewayTest {

  private static final int MEBIBYTE = 1024 * 1024;
  private static final String FILES = "/api/mediation/v1/files";
  private static final Map<String, String> AS_A_FORM =
      Map.of("Content-Type", "multipart/form-data; boundary=x");
  private static final Duration TWICE_THE_READ_TIMEOUT = Duration.ofSeconds(2);
  private static final String USERS = "/api/commerce/v1/users";

  @Test
  void onePersonMayAskAHundredTimesInTenSeconds() throws Exception {
    try (TestBrowser busy = Staff.signedIn("lena.catalog");
        TestBrowser colleague = Staff.signedIn("emil.orders")) {
      int before = StubCommerce.requests();
      for (int call = 0; call < 100; call++) {
        assertThat(busy.get(GATEWAY + USERS).statusCode()).isEqualTo(201);
      }

      HttpResponse<String> refused = busy.get(GATEWAY + USERS);

      assertThat(refused.statusCode()).isEqualTo(429);
      assertThat(refused.body()).contains("urn:chargeline:problem:limit.requests");
      assertThat(refused.headers().firstValue("X-Content-Type-Options")).contains("nosniff");
      assertThat(refused.headers().firstValue("Content-Security-Policy")).isPresent();
      int wait = Integer.parseInt(refused.headers().firstValue("Retry-After").orElseThrow());
      assertThat(wait).isBetween(1, 10);
      assertThat(StubCommerce.requests()).isEqualTo(before + 100);
      assertThat(colleague.get(GATEWAY + USERS).statusCode()).isEqualTo(201);

      Thread.sleep(wait * 1000L);
      assertThat(busy.get(GATEWAY + USERS).statusCode()).isEqualTo(201);
    }
  }

  @Test
  void aBodyMayHaveOneMebibyteAndMustSayHowLongItIs() throws Exception {
    try (TestBrowser browser = Staff.signedIn("emil.orders")) {
      byte[] tooLong = new byte[MEBIBYTE + 1];
      assertThat(post(browser, BodyPublishers.ofByteArray(tooLong, 0, MEBIBYTE), Map.of()))
          .extracting(HttpResponse::statusCode)
          .isEqualTo(201);
      int before = StubCommerce.requests();

      HttpResponse<String> refused = post(browser, BodyPublishers.ofByteArray(tooLong), Map.of());
      assertThat(refused.statusCode()).isEqualTo(413);
      assertThat(refused.body()).contains("urn:chargeline:problem:body.too-large");

      HttpResponse<String> endless =
          post(
              browser,
              BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(tooLong)),
              Map.of());
      assertThat(endless.statusCode()).isEqualTo(411);
      assertThat(endless.body()).contains("urn:chargeline:problem:body.length-required");

      assertThat(StubCommerce.requests()).isEqualTo(before);
    }
  }

  @Test
  void onlyAUsageFileMayHaveSixtyFiveMebibytes() throws Exception {
    try (TestBrowser browser = Staff.signedIn("emil.orders")) {
      byte[] file = new byte[65 * MEBIBYTE];

      HttpResponse<String> passed =
          post(browser, FILES, BodyPublishers.ofByteArray(file), AS_A_FORM);
      assertThat(passed.statusCode()).isEqualTo(200);
      assertThat(passed.headers().firstValue("X-Body-Length")).contains("" + 65 * MEBIBYTE);

      assertThat(answerToTheHeadersOf(browser, 65L * MEBIBYTE + 1))
          .startsWith("HTTP/1.1 413")
          .contains("body.too-large", "65 MiB");

      assertThat(
              post(
                      browser,
                      "/api/mediation/v1/events",
                      BodyPublishers.ofByteArray(file, 0, MEBIBYTE + 1),
                      Map.of())
                  .statusCode())
          .isEqualTo(413);
    }
  }

  @Test
  void aSlowUploadIsNotBrokenOff() throws Exception {
    try (TestBrowser browser = Staff.signedIn("emil.orders")) {
      byte[] file = new byte[4 * MEBIBYTE];
      BodyPublisher slow =
          BodyPublishers.fromPublisher(
              BodyPublishers.ofInputStream(() -> new Slow(file)), file.length);

      HttpResponse<String> passed = post(browser, FILES, slow, AS_A_FORM);

      assertThat(passed.statusCode()).isEqualTo(200);
      assertThat(passed.headers().firstValue("X-Body-Length")).contains("" + file.length);
    }
  }

  private static final class Slow extends ByteArrayInputStream {

    private boolean waited;

    private Slow(byte[] content) {
      super(content);
    }

    @Override
    public synchronized int read(byte[] into, int from, int length) {
      if (!waited && pos > count / 2) {
        waited = true;
        LockSupport.parkNanos(TWICE_THE_READ_TIMEOUT.toNanos());
      }
      return super.read(into, from, length);
    }
  }

  @Test
  void theHeadersMayHaveSixteenKibibytes() throws Exception {
    try (TestBrowser browser = Staff.signedIn("emil.orders")) {
      assertThat(
              post(browser, BodyPublishers.noBody(), Map.of("X-Note", "x".repeat(15_000)))
                  .statusCode())
          .isEqualTo(201);
      int before = StubCommerce.requests();

      assertThat(
              post(browser, BodyPublishers.noBody(), Map.of("X-Note", "x".repeat(17_000)))
                  .statusCode())
          .isIn(400, 431);
      assertThat(StubCommerce.requests()).isEqualTo(before);
    }
  }

  private static String answerToTheHeadersOf(TestBrowser browser, long length) throws IOException {
    HttpHeaders session = new HttpHeaders();
    signedIn(browser, session);
    URI gateway = URI.create(GATEWAY);
    StringBuilder request = new StringBuilder("POST " + FILES + " HTTP/1.1\r\n");
    request.append("Host: ").append(gateway.getAuthority()).append("\r\n");
    session.forEach(
        (name, values) ->
            request.append(name).append(": ").append(values.getFirst()).append("\r\n"));
    request.append("Content-Length: ").append(length).append("\r\n\r\n");
    try (Socket socket = new Socket(gateway.getHost(), gateway.getPort())) {
      socket.setSoTimeout(5000);
      socket.getOutputStream().write(request.toString().getBytes(StandardCharsets.US_ASCII));
      socket.shutdownOutput();
      return new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  private static HttpResponse<String> post(
      TestBrowser browser, BodyPublisher body, Map<String, String> more)
      throws IOException, InterruptedException {
    return post(browser, USERS, body, more);
  }

  private static HttpResponse<String> post(
      TestBrowser browser, String path, BodyPublisher body, Map<String, String> more)
      throws IOException, InterruptedException {
    HttpHeaders session = new HttpHeaders();
    signedIn(browser, session);
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create(GATEWAY + path))
            .version(HttpClient.Version.HTTP_1_1)
            .POST(body);
    session.forEach((name, values) -> request.header(name, values.getFirst()));
    more.forEach(request::header);
    try (HttpClient client = HttpClient.newHttpClient()) {
      return client.send(request.build(), BodyHandlers.ofString());
    }
  }
}
