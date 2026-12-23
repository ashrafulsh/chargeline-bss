package dev.chargeline.gateway;

import dev.chargeline.platform.test.LocalKeycloak;
import dev.chargeline.platform.test.PinnedImages;
import dev.chargeline.platform.test.ScriptRun;
import dev.chargeline.platform.test.TestBrowser;
import dev.chargeline.platform.test.TestIdentity;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

final class Staff {

  private static final Map<String, Map<String, String>> LOGINS = createdByTheScript();

  private Staff() {}

  static void createAgain() {
    createdByTheScript();
  }

  static TestBrowser signedIn(String username) {
    TestBrowser browser = new TestBrowser();
    HttpResponse<String> landed = signIn(browser, username, "/console");
    if (!landed.uri().toString().equals(LocalKeycloak.gatewayAddress() + "/console")) {
      throw new AssertionError(username + " landed on " + landed.uri() + ": " + landed.body());
    }
    return browser;
  }

  static HttpResponse<String> signIn(TestBrowser browser, String username, String page) {
    HttpResponse<String> form =
        browser.follow(browser.get(LocalKeycloak.gatewayAddress() + "/auth/login?return=" + page));
    return givePassword(browser, form, username);
  }

  static HttpResponse<String> givePassword(
      TestBrowser browser, HttpResponse<String> form, String username) {
    return browser.follow(
        browser.submit(
            form, Map.of("username", username, "password", LOGINS.get(username).get("password"))));
  }

  static String oneTimeCode(String username) {
    return TestBrowser.oneTimeCode(LOGINS.get(username).get("seed"));
  }

  static String tokenFor(RestClient keycloak, String client, String username) {
    return (String)
        keycloak
            .post()
            .uri("/protocol/openid-connect/token")
            .contentType(MediaType.APPLICATION_FORM_URLENCODED)
            .body(
                MultiValueMap.fromSingleValue(
                    Map.of(
                        "grant_type",
                        "password",
                        "client_id",
                        client,
                        "username",
                        username,
                        "password",
                        LOGINS.get(username).get("password"),
                        "totp",
                        oneTimeCode(username))))
            .retrieve()
            .body(Map.class)
            .get("access_token");
  }

  static HttpResponse<String> post(TestBrowser browser, String path) {
    return browser.post(
        LocalKeycloak.gatewayAddress() + path,
        Map.of(),
        Map.of("X-XSRF-TOKEN", browser.cookies().get("__Host-cl-csrf")));
  }

  private static Map<String, Map<String, String>> createdByTheScript() {
    try {
      ScriptRun run =
          ScriptRun.of(
              Map.of(
                  "CHARGELINE_SECRETS_DIR", LocalKeycloak.secretsFolder().toString(),
                  "CHARGELINE_KEYCLOAK", LocalKeycloak.address()),
              PinnedImages.REPOSITORY.resolve("scripts/identity.py").toString(),
              "demo",
              TestIdentity.LARKFIELD.toString(),
              TestIdentity.QUILLON.toString());
      if (run.exit() != 0) {
        throw new AssertionError(run.output());
      }
      return JsonMapper.shared()
          .readValue(
              Files.readString(LocalKeycloak.secretsFolder().resolve("demo_staff.json")),
              new TypeReference<>() {});
    } catch (IOException missing) {
      throw new UncheckedIOException(missing);
    }
  }
}
