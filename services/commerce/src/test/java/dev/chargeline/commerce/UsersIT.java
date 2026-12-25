package dev.chargeline.commerce;

import static dev.chargeline.platform.test.TestIdentity.LARKFIELD;
import static dev.chargeline.platform.test.TestIdentity.QUILLON;
import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.commerce.application.StaffLogins;
import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.test.KeycloakAdmin;
import dev.chargeline.platform.test.LocalKeycloak;
import dev.chargeline.platform.test.LocalServices;
import dev.chargeline.platform.test.RoundTrips;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(RoundTrips.class)
@ContextConfiguration(initializers = {LocalServices.class, LocalKeycloak.class})
class UsersIT {

  private static final String USERS = "/api/commerce/v1/users";
  private static final ParameterizedTypeReference<Map<String, Object>> OBJECT =
      new ParameterizedTypeReference<>() {};

  @Autowired private RestTestClient client;
  @Autowired private StaffLogins logins;
  @Autowired private RoundTrips roundTrips;
  @Autowired private JdbcClient database;
  @Autowired private TransactionTemplate transaction;
  private final Map<UUID, Administrator> administrators = new HashMap<>();
  private KeycloakAdmin keycloak;

  @BeforeEach
  void readKeycloakAsItsAdministrator() {
    keycloak = new KeycloakAdmin();
  }

  @AfterEach
  void resume() {
    LocalKeycloak.resume();
    administrators.values().forEach(left -> keycloak.enable(left.username(), false));
  }

  @Test
  void theServiceAsksTheWalletAsItselfAndForNoOperator(
      @Value("${keycloak_commerce_client}") String secret) {
    Map<String, Object> login =
        RestClient.create(LocalKeycloak.issuer())
            .post()
            .uri("/protocol/openid-connect/token")
            .headers(headers -> headers.setBasicAuth("chargeline-commerce", secret))
            .contentType(MediaType.APPLICATION_FORM_URLENCODED)
            .body("grant_type=client_credentials")
            .retrieve()
            .body(OBJECT);
    String claims = login.get("access_token").toString().split("\\.")[1];
    JsonNode token = JsonMapper.shared().readTree(Base64.getUrlDecoder().decode(claims));

    assertThat(token.get("roles").valueStream().map(JsonNode::asString))
        .containsExactly("svc-commerce");
    assertThat(token.get("aud").asString()).isEqualTo("chargeline-api");
    assertThat(token.has("tenant_id")).isFalse();
    assertThat(token.has("realm_access")).isFalse();
  }

  @Test
  void newLoginBelongsToTheOperatorOfTheCallerWhateverTheBodySays() {
    String name = fresh();

    Map<String, Object> created =
        ask(
            HttpMethod.POST,
            USERS,
            LARKFIELD,
            """
            {"username":"%s","firstName":"Zoë","lastName":"O'Hara","roles":["agent","auditor"],
             "tenantId":"%s","tenant_id":"%s","attributes":{"tenant_id":["%s"]}}
            """
                .formatted(name, QUILLON, QUILLON, QUILLON),
            201);

    assertThat((String) created.get("password")).hasSizeGreaterThanOrEqualTo(16);
    Map<String, Object> stored = keycloak.user(name);
    assertThat(stored.get("id")).isEqualTo(created.get("id"));
    assertThat(stored.get("lastName")).isEqualTo("O'Hara");
    assertThat(stored.get("attributes"))
        .isEqualTo(Map.of("tenant_id", List.of(LARKFIELD.toString())));
    assertThat(stored.get("requiredActions"))
        .isEqualTo(List.of("CONFIGURE_TOTP", "UPDATE_PASSWORD"));
    assertThat(keycloak.roles(name)).contains("agent", "auditor").doesNotContain("tenant-admin");
    assertThat(ask(HttpMethod.GET, USERS + "/" + created.get("id"), LARKFIELD, null, 200))
        .isEqualTo(
            Map.of(
                "version",
                tag(USERS + "/" + created.get("id"), LARKFIELD).replace("\"", ""),
                "user",
                Map.of(
                    "id",
                    created.get("id"),
                    "username",
                    name,
                    "firstName",
                    "Zoë",
                    "lastName",
                    "O'Hara",
                    "enabled",
                    true),
                "roles",
                List.of("agent", "auditor")));
  }

  @Test
  void listShowsTheStaffOfTheOwnOperatorPageByPage() {
    List<String> own = List.of(create(LARKFIELD, "agent"), create(LARKFIELD, "auditor"));
    String foreign = create(QUILLON, "agent");
    String customer = fresh();
    keycloak.create(
        customer,
        Map.of(
            "tenant_id",
            List.of(LARKFIELD.toString()),
            "customer_id",
            List.of(UUID.randomUUID().toString())));

    List<String> seen = new ArrayList<>();
    String next = "";
    while (next != null) {
      Map<String, Object> page =
          ask(HttpMethod.GET, USERS + "?limit=1" + next, LARKFIELD, null, 200);
      names(page).forEach(seen::add);
      next = page.get("next") instanceof String mark ? "&after=" + mark : null;
    }

    assertThat(seen)
        .doesNotHaveDuplicates()
        .isSorted()
        .containsAll(own)
        .doesNotContain(foreign, customer);
    assertThat(names(ask(HttpMethod.GET, USERS + "?limit=100", LARKFIELD, null, 200)))
        .isEqualTo(seen);
  }

  @Test
  void aPageMarkBelongsToOneOperatorAndCannotBeWritten() {
    create(LARKFIELD, "agent");
    String mark =
        (String) ask(HttpMethod.GET, USERS + "?limit=1", LARKFIELD, null, 200).get("next");

    assertThat(problem(HttpMethod.GET, "?after=" + mark, QUILLON, null, 400))
        .isEqualTo("cursor-invalid");
    assertThat(problem(HttpMethod.GET, "?after=25", LARKFIELD, null, 400))
        .isEqualTo("cursor-invalid");
    assertThat(problem(HttpMethod.GET, "?limit=101", LARKFIELD, null, 400))
        .isEqualTo("limit-invalid");
  }

  @Test
  void theSecondOfTwoAdministratorsHasToReadAgain() {
    String name = create(LARKFIELD, "agent");
    String path = USERS + id(name);
    String read = tag(path, LARKFIELD);

    change(path, read, "{\"roles\":[\"auditor\"]}").expectStatus().isOk();

    change(path, read, "{\"enabled\":false}")
        .expectStatus()
        .isEqualTo(412)
        .expectBody()
        .jsonPath("$.type")
        .isEqualTo("urn:chargeline:problem:changed-meanwhile");
    change(path, null, "{\"enabled\":false}").expectStatus().isEqualTo(428);
    assertThat(keycloak.user(name).get("enabled")).isEqualTo(true);
    assertThat(keycloak.roles(name)).contains("auditor");

    String now = tag(path, LARKFIELD);
    assertThat(
            change(path, now, "{\"enabled\":false}")
                .expectStatus()
                .isOk()
                .returnResult()
                .getResponseHeaders()
                .getETag())
        .isEqualTo(tag(path, LARKFIELD))
        .isNotEqualTo(now);
  }

  @Test
  void moreStaffAndMoreRolesNeedNoMoreCalls() {
    for (int count = 0; count < 50; count++) {
      keycloak.create(fresh(), Map.of("tenant_id", List.of(LARKFIELD.toString())));
    }
    String name = create(LARKFIELD, "agent");
    String path = USERS + id(name);
    ask(HttpMethod.GET, USERS, LARKFIELD, null, 200);

    List<String> one = callsOf(USERS + "?limit=1", 1, 1);
    List<String> fifty = callsOf(USERS + "?limit=60", 50, 60);
    assertThat(fifty).hasSameSizeAs(one).hasSizeLessThanOrEqualTo(3);

    callsOfChange(path, "[\"finance-controller\"]");
    assertThat(callsOfChange(path, "[\"auditor\"]"))
        .hasSameSizeAs(
            callsOfChange(
                path,
                "[\"agent\",\"ra-analyst\",\"catalog-manager\",\"order-operator\","
                    + "\"billing-operator\",\"finance-controller\",\"agent-supervisor\"]"));
  }

  private List<String> callsOf(String path, int least, int most) {
    roundTrips.during(
        () ->
            assertThat(names(ask(HttpMethod.GET, path, LARKFIELD, null, 200)))
                .hasSizeBetween(least, most));
    return roundTrips.seen();
  }

  private List<String> callsOfChange(String path, String roles) {
    String read = tag(path, LARKFIELD);
    roundTrips.during(() -> change(path, read, "{\"roles\":" + roles + "}").expectStatus().isOk());
    return roundTrips.seen();
  }

  @Test
  void loginOfAnotherOperatorDoesNotExistForTheCaller() {
    String name = create(QUILLON, "agent");

    refusedAsUnknown(name);

    assertThat(keycloak.user(name).get("enabled")).isEqualTo(true);
    assertThat(keycloak.roles(name)).contains("agent").doesNotContain("auditor");
  }

  @Test
  void customersAndPeopleOfNoOperatorAreNotStaff() {
    String customer = fresh();
    keycloak.create(
        customer,
        Map.of(
            "tenant_id",
            List.of(LARKFIELD.toString()),
            "customer_id",
            List.of(UUID.randomUUID().toString())));
    String nobodys = fresh();
    keycloak.create(nobodys, Map.of());

    refusedAsUnknown(customer);
    refusedAsUnknown(nobodys);
    assertThat(problem(HttpMethod.GET, "/" + UUID.randomUUID(), LARKFIELD, null, 404))
        .isEqualTo("user.unknown");
  }

  @ParameterizedTest
  @ValueSource(strings = {"platform-admin", "customer", "partner-api", "mfa-required", "nothing"})
  void rolesOutsideTheStaffCannotBeGiven(String role) {
    String name = fresh();
    problem(
        HttpMethod.POST,
        "",
        LARKFIELD,
        """
        {"username":"%s","firstName":"A","lastName":"B","roles":["agent","%s"]}
        """
            .formatted(name, role),
        400);
    assertThat(keycloak.knows(name)).isFalse();

    String known = create(LARKFIELD, "agent");
    problem(HttpMethod.PATCH, id(known), LARKFIELD, "{\"roles\":[\"" + role + "\"]}", 400);
    assertThat(keycloak.roles(known)).contains("agent").doesNotContain(role);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "{\"username\":\"No.Capitals\",\"firstName\":\"A\",\"lastName\":\"B\",\"roles\":[\"agent\"]}",
        "{\"username\":\"ab\",\"firstName\":\"A\",\"lastName\":\"B\",\"roles\":[\"agent\"]}",
        "{\"username\":\"some.body\",\"firstName\":\"\",\"lastName\":\"B\",\"roles\":[\"agent\"]}",
        "{\"username\":\"some.body\",\"firstName\":\"A\",\"lastName\":\"<b>\",\"roles\":[\"agent\"]}",
        "{\"username\":\"some.body\",\"firstName\":\"A\",\"lastName\":\"B\",\"roles\":[]}",
        "{\"username\":\"some.body\",\"firstName\":7,\"lastName\":\"B\",\"roles\":[\"agent\"]}",
        "{\"username\":\"some.body\",\"firstName\":\"A\",\"lastName\":\"B\"}",
        "{\"firstName\":\"A\",\"lastName\":\"B\",\"roles\":[\"agent\"]}"
      })
  void incompleteOrWrongValuesCreateNothing(String body) {
    problem(HttpMethod.POST, "", LARKFIELD, body, 400);
    assertThat(keycloak.knows("some.body")).isFalse();
  }

  @Test
  void oversizedRequestIsRefusedBeforeItIsRead() {
    problem(HttpMethod.POST, "", LARKFIELD, body("some.body", "agent") + " ".repeat(100_000), 400);
    assertThat(keycloak.knows("some.body")).isFalse();
  }

  @Test
  void takenNameIsRefused() {
    String name = create(QUILLON, "agent");

    assertThat(problem(HttpMethod.POST, "", LARKFIELD, body(name, "agent"), 409))
        .isEqualTo("user.name-taken");
  }

  @Test
  void lastAdministratorStays() {
    String first = administrator(QUILLON).username();

    assertThat(problem(HttpMethod.PATCH, id(first), QUILLON, "{\"roles\":[\"agent\"]}", 409))
        .isEqualTo("user.last-admin");
    assertThat(problem(HttpMethod.PATCH, id(first), QUILLON, "{\"enabled\":false}", 409))
        .isEqualTo("user.last-admin");
    assertThat(keycloak.roles(first)).contains("tenant-admin");
    assertThat(keycloak.user(first).get("enabled")).isEqualTo(true);

    create(LARKFIELD, "tenant-admin");
    assertThat(problem(HttpMethod.PATCH, id(first), QUILLON, "{\"enabled\":false}", 409))
        .isEqualTo("user.last-admin");

    String second = create(QUILLON, "tenant-admin");
    ask(HttpMethod.PATCH, USERS + id(first), QUILLON, "{\"enabled\":false}", 200);
    administrators.put(QUILLON, new Administrator(second, id(second).substring(1), QUILLON));
    assertThat(problem(HttpMethod.PATCH, id(second), QUILLON, "{\"roles\":[\"agent\"]}", 409))
        .isEqualTo("user.last-admin");
    ask(HttpMethod.PATCH, USERS + id(first), QUILLON, "{\"enabled\":true}", 200);
    ask(HttpMethod.PATCH, USERS + id(second), QUILLON, "{\"roles\":[\"agent\"]}", 200);
  }

  @Test
  void everyChangeCountsAtOnceAndEndsTheSessions() {
    String name = create(LARKFIELD, "agent");
    long before = keycloak.signedOutTimes(id(name).substring(1));

    Map<String, Object> changed =
        ask(
            HttpMethod.PATCH,
            USERS + id(name),
            LARKFIELD,
            "{\"enabled\":false,\"roles\":[\"auditor\",\"ra-analyst\"]}",
            200);

    assertThat(changed.get("roles")).isEqualTo(List.of("auditor", "ra-analyst"));
    assertThat(keycloak.roles(name)).contains("auditor", "ra-analyst").doesNotContain("agent");
    assertThat(keycloak.user(name).get("enabled")).isEqualTo(false);
    assertThat(keycloak.user(name).get("attributes"))
        .isEqualTo(Map.of("tenant_id", List.of(LARKFIELD.toString())));
    assertThat(keycloak.signedOutTimes(id(name).substring(1))).isEqualTo(before + 1);
    problem(HttpMethod.PATCH, id(name), LARKFIELD, "{}", 400);
    change(USERS + id(name), "\"an-older-one\"", "{}").expectStatus().isBadRequest();
    change(USERS + id(name), "\"an-older-one\"", "{\"roles\":[]}").expectStatus().isBadRequest();
  }

  @Test
  void administratorWhoWasLockedOrDemotedChangesNothingWithAnOlderToken() {
    Administrator locked = administrator(LARKFIELD);
    keycloak.enable(locked.username(), false);
    keepsOut(locked);
    assertThat(keycloak.user(locked.username()).get("enabled")).isEqualTo(false);

    administrators.clear();
    Administrator demoted = administrator(LARKFIELD);
    keycloak.takeRole(demoted.username(), "tenant-admin");
    keepsOut(demoted);
    assertThat(keycloak.roles(demoted.username())).doesNotContain("tenant-admin");
  }

  private void keepsOut(Administrator caller) {
    String name = fresh();
    assertThat(
            problem(
                HttpMethod.PATCH,
                "/" + caller.id(),
                LARKFIELD,
                "{\"enabled\":true,\"roles\":[\"tenant-admin\"]}",
                403))
        .isEqualTo("access.denied");
    assertThat(problem(HttpMethod.POST, "", LARKFIELD, body(name, "tenant-admin"), 403))
        .isEqualTo("access.denied");
    assertThat(keycloak.knows(name)).isFalse();
  }

  @Test
  void roleThatNeedsACodeAsksForItsSetupEvenInTheMiddleOfASignIn() {
    String name = create(LARKFIELD, "agent");
    assertThat(keycloak.user(name).get("requiredActions")).isEqualTo(List.of("UPDATE_PASSWORD"));

    ask(HttpMethod.PATCH, USERS + id(name), LARKFIELD, "{\"roles\":[\"auditor\"]}", 200);

    assertThat(keycloak.user(name).get("requiredActions"))
        .isEqualTo(List.of("CONFIGURE_TOTP", "UPDATE_PASSWORD"));
  }

  @Test
  void onlyAnOldLoginWithoutAnyRoleOfTheOwnOperatorCountsAsUnfinished() {
    Instant later = Instant.now().plusSeconds(60);
    String unfinished = fresh();
    keycloak.create(unfinished, Map.of("tenant_id", List.of(LARKFIELD.toString())));
    String working = create(LARKFIELD, "agent");

    assertThat(logins.removeUnfinished(LARKFIELD, working, later)).isFalse();
    assertThat(logins.removeUnfinished(QUILLON, unfinished, later)).isFalse();
    assertThat(logins.removeUnfinished(LARKFIELD, fresh(), later)).isFalse();
    assertThat(problem(HttpMethod.POST, "", LARKFIELD, body(unfinished, "agent"), 409))
        .isEqualTo("user.name-taken");
    assertThat(logins.removeUnfinished(LARKFIELD, unfinished, later)).isTrue();

    assertThat(keycloak.knows(working)).isTrue();
    assertThat(keycloak.knows(unfinished)).isFalse();
  }

  @Test
  void silentLoginServiceIsNamed() {
    administrator(LARKFIELD);
    LocalKeycloak.pause();

    assertThat(problem(HttpMethod.GET, "", LARKFIELD, null, 503)).isEqualTo("login.unavailable");
  }

  @Test
  void rolesAreCountedBeforeTheyAreRead() {
    String ten = String.join(",", Collections.nCopies(10, "\"agent\""));

    assertThat(
            problem(
                HttpMethod.PATCH,
                "/" + UUID.randomUUID(),
                LARKFIELD,
                "{\"roles\":[" + ten + "]}",
                400))
        .isEqualTo("user.invalid");
  }

  @Test
  void aNewNameIsKeptWithTheOldOneBesideItAndSignsNobodyOut() {
    String name = create(LARKFIELD, "agent");
    String path = USERS + id(name);
    String read = tag(path, LARKFIELD);
    long before = keycloak.signedOutTimes(id(name).substring(1));

    ask(HttpMethod.PATCH, path, LARKFIELD, "{\"lastName\":\"O'Hara\"}", 200);

    assertThat(keycloak.user(name).get("lastName")).isEqualTo("O'Hara");
    assertThat(keycloak.user(name).get("firstName")).isEqualTo("Test");
    assertThat(keycloak.user(name).get("enabled")).isEqualTo(true);
    assertThat(keycloak.roles(name)).contains("agent");
    assertThat(keycloak.signedOutTimes(id(name).substring(1))).isEqualTo(before);
    assertThat(tag(path, LARKFIELD)).isNotEqualTo(read);
    assertThat(problem(HttpMethod.PATCH, id(name), LARKFIELD, "{\"lastName\":\"<b>\"}", 400))
        .isEqualTo("user.invalid");
    assertThat(entriesAbout(name))
        .containsExactly(
            "test.person USER tenant-admin user.create null -> {\"roles\": [\"agent\"],"
                + " \"enabled\": true, \"lastName\": \"Person\", \"firstName\": \"Test\"}",
            "test.person USER tenant-admin user.change {\"lastName\": \"Person\"} ->"
                + " {\"lastName\": \"O'Hara\"}");
  }

  private List<String> entriesAbout(String username) {
    return TenantContext.call(
        LARKFIELD,
        () ->
            transaction.execute(
                status ->
                    database
                        .sql(
                            "select concat_ws(' ', actor_id, actor_kind, role, action,"
                                + " coalesce(before::text, 'null'), '->', after) from audit_entry"
                                + " where subject_type = 'user' and subject_id = ? order by seq")
                        .param(username)
                        .query(String.class)
                        .list()));
  }

  private void refusedAsUnknown(String name) {
    String id = id(name);
    assertThat(problem(HttpMethod.GET, id, LARKFIELD, null, 404)).isEqualTo("user.unknown");
    assertThat(
            problem(
                HttpMethod.PATCH,
                id,
                LARKFIELD,
                "{\"enabled\":false,\"roles\":[\"auditor\"]}",
                404))
        .isEqualTo("user.unknown");
  }

  private String create(UUID tenant, String role) {
    String name = fresh();
    ask(HttpMethod.POST, USERS, tenant, body(name, role), 201);
    return name;
  }

  private Administrator administrator(UUID tenant) {
    return administrators.computeIfAbsent(tenant, own -> Administrator.of(own, keycloak));
  }

  private String id(String username) {
    return "/" + keycloak.user(username).get("id");
  }

  private static String fresh() {
    return "p" + UUID.randomUUID().toString().substring(0, 18);
  }

  private static String body(String name, String role) {
    return """
        {"username":"%s","firstName":"Test","lastName":"Person","roles":["%s"]}
        """
        .formatted(name, role);
  }

  @SuppressWarnings("unchecked")
  private static List<String> names(Map<String, Object> page) {
    return ((List<Map<String, Object>>) page.get("items"))
        .stream().map(user -> (String) user.get("username")).toList();
  }

  private String problem(HttpMethod method, String path, UUID tenant, String body, int status) {
    ProblemDetail problem =
        call(method, USERS + path, tenant, body)
            .expectStatus()
            .isEqualTo(status)
            .expectBody(ProblemDetail.class)
            .returnResult()
            .getResponseBody();
    return String.valueOf(problem.getType()).replace("urn:chargeline:problem:", "");
  }

  private Map<String, Object> ask(
      HttpMethod method, String path, UUID tenant, String body, int status) {
    return call(method, path, tenant, body)
        .expectStatus()
        .isEqualTo(status)
        .expectBody(OBJECT)
        .returnResult()
        .getResponseBody();
  }

  private String tag(String path, UUID tenant) {
    return call(HttpMethod.GET, path, tenant, null).returnResult().getResponseHeaders().getETag();
  }

  private RestTestClient.ResponseSpec change(String path, String ifMatch, String body) {
    RestTestClient.RequestBodySpec request =
        client
            .patch()
            .uri(path)
            .headers(headers -> headers.setBearerAuth(administrator(LARKFIELD).token()));
    if (ifMatch != null) {
      request.header("If-Match", ifMatch);
    }
    return request.contentType(MediaType.APPLICATION_JSON).body(body).exchange();
  }

  private RestTestClient.ResponseSpec call(
      HttpMethod method, String path, UUID tenant, String body) {
    String read = HttpMethod.PATCH.equals(method) ? tag(path, tenant) : null;
    RestTestClient.RequestBodySpec request =
        client
            .method(method)
            .uri(path)
            .headers(headers -> headers.setBearerAuth(administrator(tenant).token()));
    if (read != null) {
      request.header("If-Match", read);
    }
    return body == null
        ? request.exchange()
        : request.contentType(MediaType.APPLICATION_JSON).body(body).exchange();
  }
}
