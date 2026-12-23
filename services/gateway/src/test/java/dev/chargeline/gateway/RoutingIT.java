package dev.chargeline.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.Headers;
import dev.chargeline.platform.test.TestBrowser;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;

class RoutingIT extends GatewayTest {

  private static TestBrowser browser;

  @Autowired private RestTestClient anonymous;

  private RestTestClient client;

  @BeforeAll
  static void signIn() {
    browser = Staff.signedIn("nadia.agent");
  }

  @AfterAll
  static void closeTheBrowser() {
    browser.close();
  }

  @BeforeEach
  void useTheSession() {
    client = anonymous.mutate().defaultHeaders(headers -> signedIn(browser, headers)).build();
  }

  @Test
  void commercePathReachesCommerceUnchanged() {
    client
        .post()
        .uri("/api/commerce/v1/users?from=console")
        .contentType(MediaType.APPLICATION_JSON)
        .body("{\"body\":\"hello\"}")
        .exchange()
        .expectStatus()
        .isCreated()
        .expectBody(String.class)
        .isEqualTo("POST /api/commerce/v1/users?from=console {\"body\":\"hello\"}");
  }

  @Test
  void aServiceIsToldTheAddressOfTheBrowserAndNothingTheBrowserClaims() {
    client
        .post()
        .uri("/api/commerce/v1/users")
        .header("X-Forwarded-For", "203.0.113.7")
        .header("X-Forwarded-Host", "elsewhere.example")
        .header("X-Forwarded-Proto", "https")
        .header("Forwarded", "for=203.0.113.7")
        .contentType(MediaType.APPLICATION_JSON)
        .body("{}")
        .exchange()
        .expectStatus()
        .isCreated();

    Headers told = StubCommerce.lastRequest();
    assertThat(told.get("X-Forwarded-For")).containsExactly("127.0.0.1");
    assertThat(told).doesNotContainKeys("X-Forwarded-Host", "X-Forwarded-Proto", "Forwarded");
  }

  @ParameterizedTest
  @ValueSource(strings = {"charging", "mediation", "billing", "insight"})
  void everyServiceGetsItsOwnPaths(String service) {
    String path = "/api/" + service + "/v1/ops/dead-letters?source=kafka";
    client
        .get()
        .uri(path)
        .exchange()
        .expectStatus()
        .isOk()
        .expectBody(String.class)
        .isEqualTo(service + " got " + path);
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

  @Test
  void anAnswerThatBreaksOffIsNotPassedOnAsAWholeOne() {
    assertThatThrownBy(
            () ->
                client
                    .get()
                    .uri("/api/commerce/breaks-off")
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody(String.class)
                    .returnResult())
        .hasMessageContaining("IOException");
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
}
