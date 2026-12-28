package dev.chargeline.mediation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.chargeline.mediation.application.FileList;
import dev.chargeline.mediation.application.FileList.UsageFile;
import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.messaging.Envelope;
import dev.chargeline.platform.messaging.EventConsumer;
import dev.chargeline.platform.messaging.EventTopic;
import dev.chargeline.platform.test.EventContract;
import dev.chargeline.platform.test.LocalServices;
import dev.chargeline.platform.test.RoundTrips;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@SpringBootTest(
    webEnvironment = WebEnvironment.RANDOM_PORT,
    properties = "chargeline.mediation.volume=${user.dir}/target/volume")
@AutoConfigureRestTestClient
@Import(RoundTrips.class)
@ContextConfiguration(initializers = LocalServices.class)
abstract class MediationTest {

  static final JsonMapper JSON = JsonMapper.shared();
  static final String API = "/api/mediation/v1";
  static final String SOURCE = "TT-PGW-01";
  static final String NOW = "2027-01-16T09:30:00Z";
  static final String NUMBER = "+9995550100";
  static final EventTopic ACCOUNTS = EventTopic.kept("commerce.account.v1", Duration.ofDays(30));

  private static final MovableClock CLOCK = new MovableClock();

  private static final class MovableClock extends Clock {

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

  @TestConfiguration
  static class Surroundings {

    @Bean
    @Primary
    Clock movableClock() {
      return CLOCK;
    }

    @Bean
    EventTopic accountsOfCommerce() {
      return ACCOUNTS;
    }
  }

  record Answer(int status, JsonNode body, String text) {

    String problem() {
      return body.get("type").asString().replace("urn:chargeline:problem:", "");
    }

    String text(String field) {
      return body.get(field).asString();
    }

    UUID id() {
      return UUID.fromString(text("id"));
    }
  }

  @Autowired RestTestClient client;
  @Autowired RoundTrips trips;
  @Autowired JdbcClient database;
  @Autowired TransactionTemplate transaction;
  @Autowired List<EventConsumer> consumers;
  @Autowired FileList list;
  UUID operator;
  private final Map<UUID, Integer> versions = new HashMap<>();

  @BeforeEach
  void aNewOperatorWithOneSource() {
    itIs(NOW);
    operator = UUID.randomUUID();
    owner()
        .update(
            "insert into tenant (id, slug, name, currency, zone, number_prefix)"
                + " values (?, ?, 'Test', 'EUR', 'Europe/Berlin', 'TT')",
            operator,
            "t" + operator.toString().substring(0, 13));
    source(SOURCE, "clg-csv-1", true);
  }

  @AfterEach
  void theRealTime() {
    CLOCK.fixed = null;
  }

  static void itIs(String moment) {
    CLOCK.fixed = Instant.parse(moment);
  }

  UUID source(String code, String format, boolean overlapsLive) {
    UUID id = UUID.randomUUID();
    owner()
        .update(
            """
            insert into usage_source (id, tenant_id, code, format, expected_every_minutes,
              overlaps_live, created_at)
            values (?, ?, ?, ?, 60, ?, cast(? as timestamptz))
            """,
            id,
            operator,
            code,
            format,
            overlapsLive,
            CLOCK.instant().toString());
    return id;
  }

  static JdbcTemplate owner() {
    return new JdbcTemplate(
        new DriverManagerDataSource(
            LocalServices.postgres().url("mediation"),
            "postgres",
            LocalServices.postgres().superuserPassword()));
  }

  <T> T inside(Supplier<T> work) {
    return TenantContext.call(operator, () -> transaction.execute(status -> work.get()));
  }

  String person(String name, String role) {
    return LocalServices.identity()
        .token(
            Map.of(
                "tenant_id",
                operator.toString(),
                "roles",
                List.of(role),
                "preferred_username",
                name));
  }

  String tomas() {
    return person("tomas.billing", "billing-operator");
  }

  String greta() {
    return person("greta.finance", "finance-controller");
  }

  Answer get(String token, String path) {
    return call(token, HttpMethod.GET, path, null);
  }

  Answer post(String token, String path, Object body) {
    return call(token, HttpMethod.POST, path, body);
  }

  private Answer call(String token, HttpMethod method, String path, Object body) {
    var request =
        client
            .method(method)
            .uri(API + path)
            .headers(
                headers -> {
                  headers.setBearerAuth(token);
                  headers.set("Idempotency-Key", UUID.randomUUID().toString());
                });
    if (body != null) {
      request.contentType(MediaType.APPLICATION_JSON).body(JSON.writeValueAsString(body));
    }
    return answer(request);
  }

  Answer upload(byte[] content) {
    return upload("usage.txt", content);
  }

  Answer upload(String name, byte[] content) {
    return upload(tomas(), name, content);
  }

  Answer upload(String token, String name, byte[] content) {
    ContentDisposition place =
        ContentDisposition.formData().name("file").filename(name, StandardCharsets.UTF_8).build();
    HttpHeaders about = new HttpHeaders();
    about.setContentDisposition(place);
    MultiValueMap<String, Object> parts = new LinkedMultiValueMap<>();
    parts.add("file", new HttpEntity<>(content, about));
    return answer(
        client
            .post()
            .uri(API + "/files")
            .headers(headers -> headers.setBearerAuth(token))
            .contentType(MediaType.MULTIPART_FORM_DATA)
            .body(parts));
  }

  private static Answer answer(RestTestClient.RequestHeadersSpec<?> request) {
    var answer = request.exchange().expectBody(byte[].class).returnResult();
    byte[] content = answer.getResponseBody();
    String text = content == null ? "" : new String(content, StandardCharsets.UTF_8);
    return new Answer(
        answer.getStatus().value(), text.startsWith("{") ? JSON.readTree(text) : null, text);
  }

  UsageFile loaded(UsageFileText file) {
    return finished(accepted(upload(file.bytes())));
  }

  UUID accepted(Answer answer) {
    assertThat(answer.status()).as(answer.text()).isEqualTo(202);
    return answer.id();
  }

  UsageFile finished(UUID file) {
    return await()
        .atMost(Duration.ofSeconds(60))
        .pollInterval(Duration.ofMillis(50))
        .until(() -> read(file), known -> known.finishedAt() != null);
  }

  UsageFile read(UUID file) {
    return TenantContext.call(operator, () -> list.read(file));
  }

  static List<Long> counts(UsageFile file) {
    return List.of(
        file.received(), file.accepted(), file.duplicate(), file.suspended(), file.rejected());
  }

  UUID line(String number) {
    UUID line = UUID.randomUUID();
    lineIs(line, number, "ACTIVE", "2026-10-01T00:00:00Z");
    return line;
  }

  void lineIs(UUID line, String number, String state, String effectiveAt) {
    int version = 2 + versions.merge(line, 1, Integer::sum);
    ObjectNode facts =
        (ObjectNode)
            JSON.readTree(
                """
                {"subscriptionId":"%s","accountId":"%s","customerId":"%s","version":%d,
                 "state":"%s","suspended":false,"restriction":"NONE","supi":"imsi-%015d",
                 "msisdn":"%s","effectiveAt":"%s","effectiveLocalDate":"%s",
                 "activatedAt":"%s","items":[{"itemId":"%s","role":"MAIN",
                   "offeringVersionId":"%s","from":"%s"}]}
                """
                    .formatted(
                        line,
                        accountOf(line),
                        new UUID(3, line.getLeastSignificantBits()),
                        version,
                        state,
                        Math.floorMod(line.hashCode(), 1_000_000_000),
                        number,
                        effectiveAt,
                        effectiveAt.substring(0, 10),
                        version == 3 ? effectiveAt : "2026-10-01T00:00:00Z",
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        effectiveAt));
    if (state.equals("TERMINATED")) {
      facts.put("terminatedAt", effectiveAt);
    }
    String type = state.equals("TERMINATED") ? "subscription.terminated" : "subscription.changed";
    EventContract.check(type, 1, facts);
    EventConsumer listener =
        consumers.stream()
            .filter(one -> one.name().equals("mediation-lines"))
            .findFirst()
            .orElseThrow();
    inside(
        () -> {
          listener.handle(
              List.of(
                  new Envelope(
                      UUID.randomUUID(),
                      type,
                      1,
                      operator,
                      CLOCK.instant(),
                      accountOf(line).toString(),
                      facts)));
          return null;
        });
  }

  static UUID accountOf(UUID line) {
    return new UUID(7, line.getLeastSignificantBits());
  }

  List<JsonNode> sent(String type) {
    return owner()
        .queryForList(
            "select payload::text from outbox_event where tenant_id = ? and type = ? order by id",
            String.class,
            operator,
            type)
        .stream()
        .map(JSON::readTree)
        .peek(data -> EventContract.check(type, 1, data))
        .toList();
  }

  long count(String sql) {
    return owner().queryForObject(sql + " where tenant_id = ?", Long.class, operator);
  }

  UUID suspended(String recordId) {
    return owner()
        .queryForObject(
            "select id from suspense_record where tenant_id = ? and raw ->> 'recordId' = ?",
            UUID.class,
            operator,
            recordId);
  }

  void everythingAddsUp() {
    assertThat(
            inside(
                () ->
                    database
                        .sql("select file_id || ' ' || fault from verify_files()")
                        .query(String.class)
                        .list()))
        .isEmpty();
    assertThat(
            owner()
                .queryForList(
                    """
                    select event_day::text from usage_day
                     where tenant_id = ? and received_count
                       <> accepted_count + duplicate_count + suspended_count + rejected_count
                    """,
                    String.class,
                    operator))
        .isEmpty();
  }
}
