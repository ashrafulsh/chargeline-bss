package dev.chargeline.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.platform.test.TestBrowser;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CsrfIT extends GatewayTest {

  @ParameterizedTest
  @ValueSource(strings = {"/api/commerce/v1/notices", "/auth/logout"})
  void postWithTheCookieAloneIsRefused(String path) {
    try (TestBrowser browser = Staff.signedIn("nadia.agent")) {
      int before = StubCommerce.requests();

      for (Map<String, String> headers :
          List.of(Map.<String, String>of(), Map.of("X-XSRF-TOKEN", "guessed"))) {
        HttpResponse<String> answer = browser.post(GATEWAY + path, Map.of(), headers);

        assertThat(answer.statusCode()).isEqualTo(403);
        assertThat(answer.body()).contains("urn:chargeline:problem:request.foreign");
      }
      assertThat(StubCommerce.requests()).isEqualTo(before);
      assertThat(browser.get(GATEWAY + "/auth/me").statusCode()).isEqualTo(200);

      assertThat(Staff.post(browser, path).statusCode()).isIn(201, 303);
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"/", "/console", "/login", "/commerce/v1/notices", "/internal/notices"})
  void postOutsideTheSignedInPartChangesNothing(String path) {
    try (TestBrowser browser = Staff.signedIn("nadia.agent")) {
      int before = StubCommerce.requests();

      HttpResponse<String> answer = browser.post(GATEWAY + path, Map.of(), Map.of());

      assertThat(answer.statusCode()).isIn(403, 404, 405);
      assertThat(answer.headers().allValues("Set-Cookie")).isEmpty();
      assertThat(StubCommerce.requests()).isEqualTo(before);
    }
  }
}
