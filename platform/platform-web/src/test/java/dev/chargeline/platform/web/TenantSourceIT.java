package dev.chargeline.platform.web;

import static dev.chargeline.platform.test.TestIdentity.CLOSED;
import static dev.chargeline.platform.test.TestIdentity.LARKFIELD;
import static dev.chargeline.platform.test.TestIdentity.QUILLON;
import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.platform.core.SignedLinks;
import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.test.LocalServices;
import dev.chargeline.platform.test.TestIdentity;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.test.web.servlet.client.RestTestClient.ResponseSpec;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@ContextConfiguration(initializers = LocalServices.class)
class TenantSourceIT {

  private static final TestIdentity IDENTITY = LocalServices.identity();
  private static final UUID SUBJECT = UUID.fromString("0197a000-0000-7000-8000-0000000000c1");

  @Autowired private RestTestClient client;
  @Autowired private ProbeRows rows;
  @Autowired private SignedLinks links;

  @BeforeEach
  void bothTenantsHaveRows() {
    TenantContext.call(LARKFIELD, () -> rows.add("larkfield"));
    TenantContext.call(QUILLON, () -> rows.add("quillon"));
  }

  @Test
  void theTokenNamesTheTenant() {
    sees(get("/probe/token", IDENTITY.staff(QUILLON, "agent")), QUILLON);
  }

  @Test
  void headerQueryAndBodyNeverNameTheTenant() {
    sees(
        client
            .post()
            .uri("/probe/token?tenantId={other}&tenant_id={other}", QUILLON, QUILLON)
            .headers(headers -> headers.setBearerAuth(IDENTITY.staff(LARKFIELD, "agent")))
            .header("X-Tenant-Id", QUILLON.toString())
            .contentType(MediaType.APPLICATION_JSON)
            .body(Map.of("label", "mine", "tenantId", QUILLON.toString()))
            .exchange(),
        LARKFIELD);
  }

  @Test
  void aTokenWithoutATenantOrOfAClosedOneIsRefused() {
    refused(get("/probe/token", IDENTITY.withoutTenant("agent")), 403, "tenant.missing");
    refused(get("/probe/token", IDENTITY.withoutTenant("platform-admin")), 403, "tenant.missing");
    refused(get("/probe/token", IDENTITY.staff(CLOSED, "agent")), 403, "tenant.not-active");
    refused(
        get("/probe/token", IDENTITY.staff(UUID.randomUUID(), "agent")), 403, "tenant.not-active");
    refused(
        get("/probe/token", IDENTITY.token(Map.of("tenant_id", "larkfield"))),
        403,
        "tenant.not-active");
  }

  @Test
  void withoutAGoodTokenNothingAnswers() {
    Map<String, Object> larkfield = Map.of("tenant_id", LARKFIELD.toString());
    long now = Instant.now().getEpochSecond();
    List<String> bad =
        List.of(
            IDENTITY.unsigned(larkfield),
            IDENTITY.signedByAStranger(larkfield),
            IDENTITY.token(Map.of("tenant_id", LARKFIELD.toString(), "aud", "account")),
            IDENTITY.token(Map.of("tenant_id", LARKFIELD.toString(), "iss", "http://evil.example")),
            IDENTITY.token(Map.of("tenant_id", LARKFIELD.toString(), "exp", now - 2)),
            IDENTITY.token(Map.of("tenant_id", LARKFIELD.toString(), "nbf", now + 30)),
            "rubbish");

    assertThat(bad).allSatisfy(token -> refused(get("/probe/token", token), 401, "login.required"));
    refused(anonymous("/probe/token"), 401, "login.required");
    refused(anonymous("/no/such/path"), 401, "login.required");
  }

  @Test
  void whatABrowserSendsByItselfNeverSignsIn() {
    String token = IDENTITY.staff(LARKFIELD, "agent");
    for (String cookie : List.of("access_token", "Authorization", "JSESSIONID", "SESSION")) {
      refused(
          withoutToken()
              .post()
              .uri("/probe/token")
              .cookie(cookie, token)
              .contentType(MediaType.APPLICATION_JSON)
              .body(Map.of("label", "forged"))
              .exchange(),
          401,
          "login.required");
    }
    sees(get("/probe/token", token), LARKFIELD);
  }

  @Test
  void aNewSigningKeyIsLoadedWithoutARestart() {
    sees(get("/probe/token", IDENTITY.staff(LARKFIELD, "agent")), LARKFIELD);
    IDENTITY.rotateKey();
    sees(get("/probe/token", IDENTITY.staff(LARKFIELD, "agent")), LARKFIELD);
  }

  @Test
  void aSignedLinkNamesTheTenant() {
    Instant later = Instant.now().plusSeconds(60);
    String payment = links.sign("payment", LARKFIELD, SUBJECT, later);

    sees(anonymous("/probe/pay/" + payment), LARKFIELD);
    refused(anonymous("/probe/pay/callback/" + payment), 401, "link.invalid");
    refused(
        anonymous("/probe/pay/" + links.sign("payment", LARKFIELD, SUBJECT, Instant.now())),
        401,
        "link.invalid");
    refused(
        anonymous("/probe/pay/" + links.sign("payment", CLOSED, SUBJECT, later)),
        403,
        "tenant.not-active");
  }

  @Test
  void aSlugOnlySaysWhereToLook() {
    sees(anonymous("/probe/care/quillon/link"), QUILLON);
    refused(anonymous("/probe/care/nobody/link"), 404, "tenant.unknown");
    refused(anonymous("/probe/care/closed/link"), 404, "tenant.unknown");
  }

  @Test
  void onlyTheNamedServicesReachAnInternalPath() {
    String path = "/probe/internal/" + QUILLON + "/bill-to";

    sees(get(path, IDENTITY.withoutTenant("svc-billing")), QUILLON);
    sees(get(path, IDENTITY.withoutTenant("svc-charging")), QUILLON);
    refused(get(path, IDENTITY.withoutTenant("svc-insight")), 403, "service.not-allowed");
    refused(get(path, IDENTITY.staff(QUILLON, "tenant-admin")), 403, "service.not-allowed");
    refused(get(path, IDENTITY.staff(QUILLON, "svc-billing")), 403, "service.not-allowed");
    refused(anonymous(path), 401, "login.required");
    refused(
        get("/probe/internal/quillon/bill-to", IDENTITY.withoutTenant("svc-billing")),
        403,
        "tenant.not-active");
  }

  @Test
  void aPlatformAdministratorSeesNoTenantRows() {
    get("/probe/platform", IDENTITY.withoutTenant("platform-admin"))
        .expectStatus()
        .isOk()
        .expectBody(ProbeController.Seen.class)
        .isEqualTo(new ProbeController.Seen(null, List.of()));
    refused(
        get("/probe/platform", IDENTITY.staff(LARKFIELD, "tenant-admin")),
        403,
        "platform.not-allowed");
    refused(
        get("/probe/platform", IDENTITY.staff(LARKFIELD, "platform-admin")),
        403,
        "platform.not-allowed");
  }

  @Test
  void anOpenPathHasNoTenant() {
    anonymous("/probe/open")
        .expectStatus()
        .isOk()
        .expectBody(ProbeController.Seen.class)
        .isEqualTo(new ProbeController.Seen(null, List.of()));
  }

  @Test
  void anUnknownMethodIsNotAllowedRatherThanBroken() {
    client
        .method(HttpMethod.valueOf("QUERY"))
        .uri("/probe/token")
        .exchange()
        .expectStatus()
        .isEqualTo(HttpStatus.METHOD_NOT_ALLOWED);
  }

  @Test
  void anEntryThatNamesNoSourceNeverRuns() {
    get("/probe/undeclared", IDENTITY.staff(LARKFIELD, "agent")).expectStatus().is5xxServerError();
  }

  @Test
  void aThousandMixedRequestsNeverMixRows() throws Exception {
    String larkfield = IDENTITY.staff(LARKFIELD, "agent");
    String quillon = IDENTITY.staff(QUILLON, "agent");
    try (var callers = Executors.newFixedThreadPool(8)) {
      List<Callable<Void>> calls =
          IntStream.range(0, 1000)
              .<Callable<Void>>mapToObj(
                  number ->
                      () -> {
                        boolean even = number % 2 == 0;
                        sees(
                            get("/probe/slow", even ? larkfield : quillon),
                            even ? LARKFIELD : QUILLON);
                        return null;
                      })
              .toList();
      for (var call : callers.invokeAll(calls)) {
        call.get();
      }
    }
  }

  private ResponseSpec get(String path, String token) {
    return client.get().uri(path).headers(headers -> headers.setBearerAuth(token)).exchange();
  }

  private ResponseSpec anonymous(String path) {
    return withoutToken().get().uri(path).exchange();
  }

  private RestTestClient withoutToken() {
    return client
        .mutate()
        .defaultHeaders(headers -> headers.remove(HttpHeaders.AUTHORIZATION))
        .build();
  }

  private static void sees(ResponseSpec answer, UUID tenant) {
    answer
        .expectStatus()
        .isOk()
        .expectBody(ProbeController.Seen.class)
        .isEqualTo(new ProbeController.Seen(tenant, List.of(tenant)));
  }

  private static void refused(ResponseSpec answer, int status, String code) {
    answer
        .expectStatus()
        .isEqualTo(status)
        .expectHeader()
        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
        .expectBody()
        .jsonPath("$.type")
        .isEqualTo("urn:chargeline:problem:" + code);
  }
}
