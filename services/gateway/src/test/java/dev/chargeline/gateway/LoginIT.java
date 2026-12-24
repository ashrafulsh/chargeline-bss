package dev.chargeline.gateway;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import dev.chargeline.platform.test.KeycloakAdmin;
import dev.chargeline.platform.test.LocalKeycloak;
import dev.chargeline.platform.test.LocalLogin;
import dev.chargeline.platform.test.TestBrowser;
import dev.chargeline.platform.test.TestIdentity;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.Socket;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.data.redis.core.StringRedisTemplate;

class LoginIT extends GatewayTest {

  private static final String SESSION = "__Host-cl-session";
  private static final String CALL = GATEWAY + "/api/commerce/v1/users";

  @Autowired private MeterRegistry metrics;
  @Autowired private StringRedisTemplate redis;

  private TestBrowser browser;

  @BeforeEach
  void open() {
    browser = new TestBrowser();
  }

  @AfterEach
  void close() {
    LocalLogin.resumeAll();
    browser.close();
  }

  @ParameterizedTest
  @ValueSource(strings = {"/api/commerce/v1/users", "/auth/me"})
  void anonymousCallIsRefusedWithAProblem(String path) {
    refused(browser.get(GATEWAY + path), 401, "login.required");
  }

  @Test
  void personReturnsToThePageTheyAskedFor() {
    HttpResponse<String> landed =
        Staff.signIn(browser, "nadia.agent", encoded("/console/users?status=open"));

    assertThat(landed.uri()).hasToString(GATEWAY + "/console/users?status=open");
    assertThat(browser.get(GATEWAY + "/auth/me").body()).contains("\"name\":\"Nadia Brook\"");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "https://evil.example",
        "//evil.example",
        "/\\evil.example",
        "/console\r\nX-Evil: 1",
        "/console/..//evil.example",
        "/consolevil",
        "/auth/login",
        "javascript:alert(1)",
        ""
      })
  void returnAddressOutsideTheApplicationIsIgnored(String address) {
    HttpResponse<String> landed = Staff.signIn(browser, "nadia.agent", encoded(address));

    assertThat(landed.uri()).hasToString(GATEWAY + "/console");
  }

  @Test
  void cookiesAreBoundToThisHost() {
    Staff.signIn(browser, "nadia.agent", "/console");

    List<String> cookies =
        fromTheGateway().stream()
            .flatMap(answer -> answer.headers().allValues("Set-Cookie").stream())
            .toList();
    assertThat(cookies)
        .filteredOn(cookie -> cookie.startsWith(SESSION + "="))
        .isNotEmpty()
        .allSatisfy(
            cookie ->
                assertThat(cookie)
                    .contains("Path=/;", "Secure", "HttpOnly", "SameSite=Lax")
                    .doesNotContain("Domain"));
    assertThat(cookies)
        .filteredOn(cookie -> cookie.startsWith("__Host-cl-csrf="))
        .isNotEmpty()
        .allSatisfy(
            cookie ->
                assertThat(cookie)
                    .contains("Path=/", "Secure", "SameSite=Lax")
                    .doesNotContain("Domain"));
    assertThat(cookies).allMatch(cookie -> cookie.startsWith("__Host-cl-"));
  }

  @Test
  void sessionFromBeforeTheLoginIsWorthNothingAfterIt() {
    HttpResponse<String> form = browser.follow(browser.get(GATEWAY + "/auth/login"));
    String before = browser.cookies().get(SESSION);

    Staff.givePassword(browser, form, "nadia.agent");

    assertThat(before).isNotNull().isNotEqualTo(browser.cookies().get(SESSION));
    try (TestBrowser thief = new TestBrowser()) {
      thief.cookies().put(SESSION, before);
      refused(thief.get(GATEWAY + "/auth/me"), 401, "login.required");
    }
  }

  @Test
  void serviceGetsTheTokenAndNeverTheCookies() {
    signIn();

    HttpResponse<String> answer =
        browser.post(
            CALL,
            Map.of(),
            Map.of(
                "X-XSRF-TOKEN",
                browser.cookies().get("__Host-cl-csrf"),
                "Authorization",
                "Bearer chosen.by.browser"));

    assertThat(answer.statusCode()).isEqualTo(201);
    assertThat(StubCommerce.lastRequest().get("Authorization"))
        .singleElement()
        .asString()
        .startsWith("Bearer eyJ");
    assertThat(StubCommerce.lastRequest()).doesNotContainKeys("Cookie", "X-xsrf-token");
  }

  @Test
  void tokenNamesTheOperatorAndOnlyOurRoles() throws Exception {
    signIn();
    browser.get(CALL);

    JWTClaimsSet claims =
        SignedJWT.parse(
                StubCommerce.lastRequest().getFirst("Authorization").substring("Bearer ".length()))
            .getJWTClaimsSet();

    assertThat(claims.getStringListClaim("roles")).containsExactly("agent");
    assertThat(claims.getStringClaim("tenant_id")).isEqualTo(TestIdentity.LARKFIELD.toString());
    assertThat(claims.getAudience()).containsExactly("chargeline-api");
  }

  @Test
  void browserNeverSeesAToken() {
    signIn();
    browser.get(GATEWAY + "/auth/me");
    browser.get(CALL);
    Staff.post(browser, "/auth/logout");

    assertThat(fromTheGateway())
        .hasSizeGreaterThan(4)
        .allSatisfy(
            answer -> assertThat(answer.headers().map() + answer.body()).doesNotContain("eyJ"));
  }

  @Test
  void signingOutEndsTheSessionHereAndInKeycloak() {
    signIn();
    Map<String, String> old = Map.copyOf(browser.cookies());

    HttpResponse<String> answer = Staff.post(browser, "/auth/logout");

    assertThat(answer.statusCode()).isEqualTo(303);
    assertThat(TestBrowser.target(answer)).isEqualTo(GATEWAY + "/login?reason=signed-out");
    try (TestBrowser thief = new TestBrowser()) {
      thief.cookies().putAll(old);
      refused(thief.get(GATEWAY + "/auth/me"), 401, "login.required");
      assertThat(thief.follow(thief.get(GATEWAY + "/auth/login")).body()).contains("password");
    }
  }

  @Test
  void signingOutWhileKeycloakIsAwayStillAsksTheNextPersonForThePassword() {
    signIn();
    LocalKeycloak.pause();
    assertThat(Staff.post(browser, "/auth/logout").statusCode()).isEqualTo(303);
    LocalLogin.resumeAll();

    HttpResponse<String> next = browser.follow(browser.get(GATEWAY + "/auth/login"));

    assertThat(next.uri().toString()).startsWith(LocalKeycloak.address());
    assertThat(next.body()).contains("name=\"password\"");
    Staff.givePassword(browser, next, "nadia.agent");
    assertThat(browser.get(CALL).statusCode()).isEqualTo(201);
    assertThat(TestBrowser.target(browser.get(GATEWAY + "/auth/login")))
        .doesNotContain("prompt=login");
  }

  @Test
  void roleGivenLaterCountsFromANewLoginOn() {
    KeycloakAdmin admin = new KeycloakAdmin();
    signIn();
    admin.takeRole("nadia.agent", "agent");

    Staff.createAgain();

    assertThat(admin.roles("nadia.agent")).contains("agent");
    await()
        .atMost(Duration.ofSeconds(5))
        .untilAsserted(() -> refused(browser.get(CALL), 401, "login.required"));
    signIn();
    Staff.createAgain();
    assertThat(browser.get(CALL).statusCode()).isEqualTo(201);
  }

  @Test
  void loginThatASecondTabOvertookKeepsThePage() {
    HttpResponse<String> first =
        browser.follow(browser.get(GATEWAY + "/auth/login?return=/console/first"));
    browser.cookies().remove(SESSION);
    HttpResponse<String> second =
        browser.follow(browser.get(GATEWAY + "/auth/login?return=/console/second"));

    HttpResponse<String> landed = Staff.givePassword(browser, first, "nadia.agent");
    assertThat(URLDecoder.decode(landed.uri().toString(), UTF_8))
        .isEqualTo(GATEWAY + "/login?reason=failed&return=/console/second");
    assertThat(second.statusCode()).isEqualTo(200);
  }

  @Test
  void oldLoginAddressOfAPersonWhoIsAlreadySignedInGoesToTheConsole() {
    signIn();
    HttpResponse<String> landed =
        browser.follow(browser.get(GATEWAY + "/auth/callback?code=old&state=old"));
    assertThat(landed.uri()).hasPath("/console").hasNoQuery();
  }

  @Test
  void sessionEndedByAnAdministratorEndsHere() {
    Set<String> others = redis.keys("cl:sid:*");
    signIn();
    Set<String> mine = new HashSet<>(redis.keys("cl:sid:*"));
    mine.removeAll(others);
    assertThat(mine).hasSize(1);
    assertThat(browser.get(CALL).statusCode()).isEqualTo(201);

    new KeycloakAdmin().signOutEverywhere("nadia.agent");

    await()
        .atMost(Duration.ofSeconds(5))
        .untilAsserted(() -> refused(browser.get(CALL), 401, "login.required"));
    assertThat(redis.keys("cl:sid:*")).doesNotContainAnyElementsOf(mine);
  }

  @Test
  void forgedLogoutMessageEndsNothing() throws Exception {
    signIn();
    String login = redis.keys("cl:sid:*").iterator().next().substring("cl:sid:".length());
    JWTClaimsSet claims =
        new JWTClaimsSet.Builder()
            .issuer(LocalKeycloak.issuer())
            .audience("chargeline-gateway")
            .issueTime(new Date())
            .expirationTime(Date.from(Instant.now().plusSeconds(60)))
            .claim("sid", login)
            .claim("events", Map.of("http://schemas.openid.net/event/backchannel-logout", Map.of()))
            .build();
    SignedJWT foreign = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims);
    foreign.sign(new RSASSASigner(new RSAKeyGenerator(2048).generate()));

    for (String message :
        List.of("nonsense", new PlainJWT(claims).serialize(), foreign.serialize())) {
      try (TestBrowser forger = new TestBrowser()) {
        HttpResponse<String> answer =
            forger.post(
                GATEWAY + "/auth/backchannel-logout", Map.of("logout_token", message), Map.of());
        refused(answer, 400, "logout.invalid");
      }
    }

    assertThat(browser.get(CALL).statusCode()).isEqualTo(201);
  }

  @Test
  void accessTokenIsNoLogoutMessage() {
    signIn();
    browser.get(CALL);
    String token =
        StubCommerce.lastRequest().getFirst("Authorization").substring("Bearer ".length());

    HttpResponse<String> answer =
        browser.post(GATEWAY + "/auth/backchannel-logout", Map.of("logout_token", token), Map.of());

    refused(answer, 400, "logout.invalid");
    assertThat(browser.get(CALL).statusCode()).isEqualTo(201);
  }

  @Test
  void tokenThatEndsSoonIsRenewed() {
    KeycloakAdmin admin = new KeycloakAdmin();
    admin.tokensLast(20);
    try {
      signIn();
      browser.get(CALL);
      String first = StubCommerce.lastRequest().getFirst("Authorization");
      browser.get(CALL);

      assertThat(StubCommerce.lastRequest().getFirst("Authorization")).isNotEqualTo(first);
    } finally {
      admin.tokensLast(300);
    }
  }

  @Test
  void personWhoWasDisabledIsSignedOutAtTheNextRenewal() {
    KeycloakAdmin admin = new KeycloakAdmin();
    admin.tokensLast(20);
    try {
      signIn();
      admin.enable("nadia.agent", false);

      refused(browser.get(CALL), 401, "login.required");
      admin.enable("nadia.agent", true);
      refused(browser.get(CALL), 401, "login.required");
    } finally {
      admin.enable("nadia.agent", true);
      admin.tokensLast(300);
    }
  }

  @Test
  void signedInPersonGoesOnWhileKeycloakIsAway() {
    signIn();
    LocalKeycloak.pause();

    assertThat(browser.get(CALL).statusCode()).isEqualTo(201);
    try (TestBrowser other = new TestBrowser()) {
      HttpResponse<String> landed =
          other.get(GATEWAY + "/auth/login?return=" + encoded("/console/users"));
      assertThat(URLDecoder.decode(TestBrowser.target(landed), UTF_8))
          .isEqualTo(GATEWAY + "/login?reason=unavailable&return=/console/users");
    }
  }

  @Test
  void endedTokenAndNoKeycloakIsAProblemAndNotASignOut() {
    KeycloakAdmin admin = new KeycloakAdmin();
    admin.tokensLast(12);
    try {
      signIn();
      LocalKeycloak.pause();
      assertThat(browser.get(CALL).statusCode()).isEqualTo(201);
      await()
          .atMost(Duration.ofSeconds(30))
          .pollInterval(Duration.ofSeconds(2))
          .untilAsserted(() -> refused(browser.get(CALL), 503, "login.unavailable"));

      LocalLogin.resumeAll();
      assertThat(browser.get(CALL).statusCode()).isEqualTo(201);
    } finally {
      LocalLogin.resumeAll();
      admin.tokensLast(300);
    }
  }

  @Test
  @ExtendWith(OutputCaptureExtension.class)
  void withoutSessionsTheLoginSaysWhyAndThePagesStillOpen(CapturedOutput output) {
    signIn();
    LocalLogin.pauseRedis();

    refused(browser.get(CALL), 503, "sessions.unavailable");
    await()
        .untilAsserted(
            () ->
                assertThat(output.getOut().lines().filter(line -> line.contains("\"traceId\"")))
                    .anyMatch(line -> line.contains("the session store does not answer"))
                    .anyMatch(line -> line.contains("\"status\":503"))
                    .noneMatch(line -> line.contains("\"status\":500")));
    assertThat(TestBrowser.target(browser.get(GATEWAY + "/auth/login")))
        .isEqualTo(GATEWAY + "/login?reason=sessions");
    assertThat(browser.get(GATEWAY + "/login?reason=sessions").statusCode()).isEqualTo(200);
    assertThat(browser.get(GATEWAY + "/actuator/health/readiness").statusCode()).isEqualTo(200);

    LocalLogin.resumeAll();
    await()
        .atMost(Duration.ofSeconds(10))
        .untilAsserted(() -> assertThat(browser.get(CALL).statusCode()).isEqualTo(201));
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void sessionOfAnOlderVersionThatCannotBeReadHasEnded(boolean loginFirst) {
    signIn();
    redis.keys("cl:sess:sessions:*").forEach(this::storedByAnOlderVersion);

    if (!loginFirst) {
      refused(browser.get(CALL), 401, "login.required");
    }
    HttpResponse<String> landed = browser.follow(browser.get(GATEWAY + "/auth/login?return=/care"));
    assertThat(landed.uri()).hasPath("/care");
    assertThat(browser.get(CALL).statusCode()).isEqualTo(201);
  }

  private void storedByAnOlderVersion(String session) {
    redis.opsForHash().put(session, "sessionAttr:old", "unknown to this version");
  }

  @Test
  void loginThatKeycloakRefusedSaysSo() {
    double failed = logins("failed");

    HttpResponse<String> answer =
        browser.get(GATEWAY + "/auth/callback?error=access_denied&state=unknown");

    assertThat(TestBrowser.target(answer)).isEqualTo(GATEWAY + "/login?reason=failed");
    assertThat(logins("failed")).isEqualTo(failed + 1);
  }

  @Test
  void loginsAreCounted() {
    double before = logins("success");

    signIn();

    assertThat(logins("success")).isEqualTo(before + 1);
  }

  @ParameterizedTest
  @ValueSource(strings = {"/console", "/login", "/auth/me", "/api/commerce/v1/users"})
  void everyAnswerHasTheSafetyHeaders(String path) {
    HttpResponse<String> answer = browser.get(GATEWAY + path);

    assertThat(answer.headers().firstValue("Content-Security-Policy"))
        .contains(
            "default-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:;"
                + " frame-ancestors 'none'; base-uri 'none'");
    assertThat(answer.headers().firstValue("X-Content-Type-Options")).contains("nosniff");
    assertThat(answer.headers().firstValue("Referrer-Policy")).contains("same-origin");
  }

  @Test
  void pagesOpenWithoutASession() {
    Set<String> before = redis.keys("cl:*");

    HttpResponse<String> page = browser.get(GATEWAY + "/console");

    assertThat(page.statusCode()).isEqualTo(200);
    assertThat(page.headers().allValues("Set-Cookie")).isEmpty();
    assertThat(redis.keys("cl:*")).isEqualTo(before);
  }

  @Test
  void requestForAnotherHostNameIsRefused() throws Exception {
    try (Socket socket = new Socket("127.0.0.1", URI.create(GATEWAY).getPort())) {
      socket
          .getOutputStream()
          .write(
              "GET /console HTTP/1.1\r\nHost: evil.example\r\nConnection: close\r\n\r\n"
                  .getBytes(UTF_8));

      assertThat(new String(socket.getInputStream().readAllBytes(), UTF_8))
          .startsWith("HTTP/1.1 400");
    }
  }

  @Test
  void callBetweenServicesIsNotReachable() {
    signIn();

    assertThat(browser.get(GATEWAY + "/internal/0197a000-0000-7000-8000-00000000000a/x"))
        .returns(404, HttpResponse::statusCode);
    assertThat(browser.get(GATEWAY + "/api/commerce/%2e%2e/%2e%2e/internal/x"))
        .returns(400, HttpResponse::statusCode);
  }

  private void signIn() {
    Staff.signIn(browser, "nadia.agent", "/console");
    assertThat(browser.cookies()).containsKey(SESSION);
  }

  private double logins(String result) {
    return metrics.counter("cl.login", "result", result).count();
  }

  private List<HttpResponse<String>> fromTheGateway() {
    return browser.seen().stream()
        .filter(answer -> answer.uri().toString().startsWith(GATEWAY + "/"))
        .toList();
  }

  private static void refused(HttpResponse<String> answer, int status, String code) {
    assertThat(answer.statusCode()).isEqualTo(status);
    assertThat(answer.headers().firstValue("Content-Type")).contains("application/problem+json");
    assertThat(answer.body()).contains("\"type\":\"urn:chargeline:problem:" + code + "\"");
  }

  private static String encoded(String text) {
    return URLEncoder.encode(text, UTF_8);
  }
}
