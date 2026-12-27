package dev.chargeline.commerce;

import static dev.chargeline.platform.test.TestIdentity.LARKFIELD;
import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.messaging.EventTopic;
import dev.chargeline.platform.test.LocalServices;
import dev.chargeline.platform.test.RoundTrips;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(RoundTrips.class)
@ContextConfiguration(initializers = LocalServices.class)
abstract class CatalogTest {

  static final JsonMapper JSON = JsonMapper.shared();
  static final String OFFERINGS = "/api/commerce/v1/offerings";
  static final String VERSIONS = "/api/commerce/v1/offering-versions/";
  static final String SELLABLE = "/api/commerce/v1/sellable-offerings";

  private static final MovableClock CLOCK = new MovableClock();

  @DynamicPropertySource
  static void network(DynamicPropertyRegistry properties) {
    properties.add("chargeline.commerce.network", TestNetwork::address);
    properties.add("chargeline.commerce.charging", TestCharging::address);
    properties.add("spring.security.oauth2.client.registration.charging.provider", () -> "test");
    properties.add(
        "spring.security.oauth2.client.registration.charging.client-secret",
        () -> TestCharging.SECRET);
    properties.add("spring.security.oauth2.client.provider.test.token-uri", TestCharging::login);
    properties.add("chargeline.notifications.provider", TestMessages::address);
    properties.add("chargeline.notifications.pause", () -> "1h");
    properties.add("chargeline.commerce.engine-pause", () -> "1h");
    properties.add("chargeline.commerce.keeper-pause", () -> "1h");
  }

  record Answer(int status, String tag, JsonNode body) {

    String problem() {
      return body.path("type").asString().replace("urn:chargeline:problem:", "");
    }

    List<String> faults() {
      return body.path(status == 422 ? "errors" : "faults")
          .valueStream()
          .map(fault -> fault.get("code").asString() + " " + fault.get("pointer").asString())
          .toList();
    }

    String id() {
      return body.get("id").asString();
    }

    List<String> codes() {
      return body.get("items").valueStream().map(item -> item.get("code").asString()).toList();
    }
  }

  static final class MovableClock extends Clock {

    private volatile Instant fixed;

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return fixed == null ? Instant.now() : fixed;
    }
  }

  static final EventTopic BALANCES = EventTopic.kept("charging.balance.v1", Duration.ofDays(7));

  @TestConfiguration
  static class Time {

    @Bean
    EventTopic balancesOfCharging() {
      return BALANCES;
    }

    @Bean
    @Primary
    Clock movableClock() {
      return CLOCK;
    }
  }

  @Autowired RestTestClient client;
  @Autowired RoundTrips trips;
  @Autowired JdbcClient database;
  @Autowired TransactionTemplate transaction;
  UUID operator;

  @BeforeEach
  void aNewOperator() {
    operator = newOperator();
  }

  @AfterEach
  void theRealTime() {
    CLOCK.fixed = null;
    LocalServices.resumeAll();
  }

  static Clock clock() {
    return CLOCK;
  }

  static void itIs(String moment) {
    CLOCK.fixed = Instant.parse(moment);
  }

  static UUID newOperator() {
    UUID id = UUID.randomUUID();
    owner()
        .update(
            "insert into tenant (id, slug, name, currency, zone, number_prefix)"
                + " values (?, ?, 'Test', 'EUR', ?, 'TT')",
            id,
            "t" + id.toString().substring(0, 13),
            "Europe/Berlin");
    return id;
  }

  static JdbcTemplate owner() {
    return new JdbcTemplate(
        new DriverManagerDataSource(
            LocalServices.postgres().url("commerce"),
            "postgres",
            LocalServices.postgres().superuserPassword()));
  }

  <T> T inside(Supplier<T> work) {
    return TenantContext.call(operator, () -> transaction.execute(status -> work.get()));
  }

  String as(String role) {
    return LocalServices.identity().staff(operator, role);
  }

  Answer call(String role, HttpMethod method, String path, String tag, Object body) {
    return callWith(as(role), method, path, tag, body);
  }

  Answer callWith(String token, HttpMethod method, String path, String tag, Object body) {
    return callWith(token, method, path, tag, MediaType.APPLICATION_JSON, body);
  }

  Answer callWith(
      String token, HttpMethod method, String path, String tag, MediaType type, Object body) {
    RestTestClient.RequestBodySpec request =
        client
            .method(method)
            .uri(path)
            .headers(
                headers -> {
                  headers.setBearerAuth(token);
                  headers.set("Idempotency-Key", UUID.randomUUID().toString());
                  if (tag != null) {
                    headers.set(HttpHeaders.IF_MATCH, tag);
                  }
                });
    if (body != null) {
      request.contentType(type).body(body.toString());
    }
    EntityExchangeResult<byte[]> result = request.exchange().expectBody().returnResult();
    byte[] content = result.getResponseBody();
    return new Answer(
        result.getStatus().value(),
        result.getResponseHeaders().getETag(),
        content == null || content.length == 0 ? null : JSON.readTree(content));
  }

  Answer read(String path) {
    return call("catalog-manager", HttpMethod.GET, path, null, null);
  }

  Answer create(String code) {
    return create(code, "POSTPAID");
  }

  Answer create(String code, String kind) {
    return call(
        "catalog-manager",
        HttpMethod.POST,
        OFFERINGS,
        null,
        JSON.createObjectNode().put("code", code).put("kind", kind).put("name", "Field 20"));
  }

  Answer save(Answer draft, JsonNode terms) {
    return call("catalog-manager", HttpMethod.PUT, VERSIONS + draft.id(), draft.tag(), terms);
  }

  Answer publish(Answer draft) {
    return call(
        "catalog-manager", HttpMethod.POST, VERSIONS + draft.id() + "/publish", draft.tag(), null);
  }

  Answer retire(Answer version) {
    return call(
        "catalog-manager", HttpMethod.POST, VERSIONS + version.id() + "/retire", null, null);
  }

  Answer nextDraft(Answer version) {
    return call(
        "catalog-manager",
        HttpMethod.POST,
        OFFERINGS + "/" + version.body().get("offeringId").asString() + "/versions",
        null,
        null);
  }

  Answer published(String code, ObjectNode terms) {
    Answer saved = save(create(code), terms);
    assertThat(saved.faults()).isEmpty();
    Answer published = publish(saved);
    assertThat(published.status()).as(String.valueOf(published.body())).isEqualTo(200);
    return published;
  }

  static ObjectNode terms(String monthly) {
    return (ObjectNode)
        JSON.readTree(
            """
            {"name":"Field 20","description":"For home and travel","speedProfile":"MB-50",
             "channels":["STAFF","SELF_CARE"],"segments":["CONSUMER"],"requiresCodes":[],
             "monthlyPrice":{"amount":"%s","taxCategory":"DEMO-STD"},
             "usagePrices":[
               {"ratingGroup":10,"amount":"0.001","stepUnits":102400,"minimumUnits":0,
                "taxCategory":"DEMO-STD"},
               {"ratingGroup":30,"amount":"0.045","stepUnits":30,"minimumUnits":60,
                "taxCategory":"DEMO-STD"}],
             "allowances":[
               {"ratingGroups":[10],"amount":5368709120,"shareable":true,"stopWhenEmpty":false},
               {"ratingGroups":[30],"amount":18000,"shareable":false,"stopWhenEmpty":false}]}
            """
                .formatted(monthly));
  }

  static String strangersToken() {
    return LocalServices.identity().staff(LARKFIELD, "catalog-manager");
  }
}
