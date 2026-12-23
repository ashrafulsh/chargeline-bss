package dev.chargeline.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.platform.test.TestBrowser;
import java.net.http.HttpResponse;
import java.util.Map;
import org.junit.jupiter.api.Test;

class MfaIT extends GatewayTest {

  @Test
  void financeControllerNeedsTheCodeFromTheAuthenticator() {
    try (TestBrowser browser = new TestBrowser()) {
      HttpResponse<String> asked = Staff.signIn(browser, "greta.finance", "/console");
      assertThat(asked.body()).contains("name=\"otp\"");
      assertThat(browser.get(GATEWAY + "/auth/me").statusCode()).isEqualTo(401);

      HttpResponse<String> again = browser.submit(asked, Map.of("otp", "000000"));
      assertThat(again.body()).contains("name=\"otp\"");
      assertThat(browser.get(GATEWAY + "/auth/me").statusCode()).isEqualTo(401);

      HttpResponse<String> landed =
          browser.follow(browser.submit(again, Map.of("otp", Staff.oneTimeCode("greta.finance"))));
      assertThat(landed.uri()).hasToString(GATEWAY + "/console");
      assertThat(browser.get(GATEWAY + "/auth/me").statusCode()).isEqualTo(200);
    }
  }
}
