package dev.chargeline.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.platform.test.TestBrowser;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

class MeIT extends GatewayTest {

  @AfterEach
  void commerceAnswersAgain() {
    StubCommerce.tenantAnswers(200);
  }

  @Test
  void thePageLearnsWhoWorksForWhomAndMayDoWhat() {
    try (TestBrowser browser = Staff.signedIn("nadia.agent")) {
      Map<String, Object> me =
          JsonMapper.shared()
              .readValue(browser.get(GATEWAY + "/auth/me").body(), new TypeReference<>() {});

      assertThat(me)
          .containsOnlyKeys("id", "username", "name", "tenant", "roles", "permissions")
          .containsEntry("username", "nadia.agent")
          .containsEntry("name", "Nadia Brook")
          .containsEntry("roles", List.of("agent"))
          .containsEntry(
              "tenant",
              Map.of(
                  "slug", "larkfield",
                  "name", "Larkfield Mobile",
                  "currency", "EUR",
                  "zone", "Europe/Berlin"));
      assertThat(me.get("permissions").toString())
          .contains("note.write", "order.create")
          .doesNotContain("user.manage", "order.fallout.resolve");
    }
  }

  @Test
  void theOperatorIsReadOncePerSession() {
    try (TestBrowser browser = Staff.signedIn("nadia.agent")) {
      int before = StubCommerce.tenantCalls();

      for (int call = 0; call < 3; call++) {
        assertThat(browser.get(GATEWAY + "/auth/me").statusCode()).isEqualTo(200);
      }

      assertThat(StubCommerce.tenantCalls()).isEqualTo(before + 1);
    }
  }

  @Test
  void aNewLoginInTheSameSessionReadsItsOwnOperator() {
    try (TestBrowser browser = Staff.signedIn("nadia.agent")) {
      browser.get(GATEWAY + "/auth/me");
      int before = StubCommerce.tenantCalls();

      assertThat(browser.follow(browser.get(GATEWAY + "/auth/login?return=/console")).uri())
          .hasPath("/console");
      browser.get(GATEWAY + "/auth/me");

      assertThat(StubCommerce.tenantCalls()).isEqualTo(before + 1);
    }
  }

  @ParameterizedTest
  @CsvSource({
    "403,403,tenant.not-active",
    "503,503,service-unavailable",
    "401,503,service-unavailable"
  })
  void anOperatorThatCannotBeReadIsNotRemembered(int theirs, int ours, String code) {
    try (TestBrowser browser = Staff.signedIn("nadia.agent")) {
      StubCommerce.tenantAnswers(theirs);
      HttpResponse<String> refused = browser.get(GATEWAY + "/auth/me");
      assertThat(refused.statusCode()).isEqualTo(ours);
      assertThat(refused.body()).contains("urn:chargeline:problem:" + code);

      StubCommerce.tenantAnswers(200);
      assertThat(browser.get(GATEWAY + "/auth/me").statusCode()).isEqualTo(200);
    }
  }
}
