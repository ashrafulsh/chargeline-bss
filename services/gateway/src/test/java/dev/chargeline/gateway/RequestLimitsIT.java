package dev.chargeline.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.platform.test.TestBrowser;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;

class RequestLimitsIT extends GatewayTest {

  private static final int MEBIBYTE = 1024 * 1024;
  private static final String NOTICES = "/api/commerce/v1/notices";

  @Test
  void onePersonMayAskAHundredTimesInTenSeconds() throws Exception {
    try (TestBrowser busy = Staff.signedIn("lena.catalog");
        TestBrowser colleague = Staff.signedIn("emil.orders")) {
      int before = StubCommerce.requests();
      for (int call = 0; call < 100; call++) {
        assertThat(busy.get(GATEWAY + NOTICES).statusCode()).isEqualTo(201);
      }

      HttpResponse<String> refused = busy.get(GATEWAY + NOTICES);

      assertThat(refused.statusCode()).isEqualTo(429);
      assertThat(refused.body()).contains("urn:chargeline:problem:limit.requests");
      assertThat(refused.headers().firstValue("X-Content-Type-Options")).contains("nosniff");
      assertThat(refused.headers().firstValue("Content-Security-Policy")).isPresent();
      int wait = Integer.parseInt(refused.headers().firstValue("Retry-After").orElseThrow());
      assertThat(wait).isBetween(1, 10);
      assertThat(StubCommerce.requests()).isEqualTo(before + 100);
      assertThat(colleague.get(GATEWAY + NOTICES).statusCode()).isEqualTo(201);

      Thread.sleep(wait * 1000L);
      assertThat(busy.get(GATEWAY + NOTICES).statusCode()).isEqualTo(201);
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

  private static HttpResponse<String> post(
      TestBrowser browser, BodyPublisher body, Map<String, String> more)
      throws IOException, InterruptedException {
    HttpHeaders session = new HttpHeaders();
    signedIn(browser, session);
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create(GATEWAY + NOTICES))
            .version(HttpClient.Version.HTTP_1_1)
            .POST(body);
    session.forEach((name, values) -> request.header(name, values.getFirst()));
    more.forEach(request::header);
    try (HttpClient client = HttpClient.newHttpClient()) {
      return client.send(request.build(), BodyHandlers.ofString());
    }
  }
}
