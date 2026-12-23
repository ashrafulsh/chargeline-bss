package dev.chargeline.platform.messaging;

import static dev.chargeline.platform.messaging.Effects.message;
import static dev.chargeline.platform.messaging.ProbeApplication.FACTS;
import static dev.chargeline.platform.messaging.ProbeApplication.WORK;
import static dev.chargeline.platform.test.TestIdentity.LARKFIELD;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.chargeline.platform.test.LocalServices;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.web.servlet.client.RestTestClient;
import tools.jackson.databind.JsonNode;

@AutoConfigureRestTestClient
class DeadLettersIT extends MessagingTest {

  private static final String LIST = "/api/commerce/v1/ops/dead-letters";
  private static final int TRIES = 4;

  @Autowired private RestTestClient client;
  @Autowired private DeadLetterTopics dead;

  @Test
  void anEventIsHandledOnceHoweverOftenItIsReplayed() {
    String key = freshKey();
    publish(FACTS, List.of(message(key, 7, TRIES)));
    JsonNode letter = awaitLetter("kafka", key);

    assertThat(letter.get("target").asString()).isEqualTo(FACTS.name());
    assertThat(letter.get("consumer").asString()).isEqualTo("recorder");
    assertThat(letter.get("type").asString()).isEqualTo("fact.noted");
    assertThat(letter.get("tenantId").asString()).isEqualTo(LARKFIELD.toString());
    assertThat(letter.get("tries").asInt()).isEqualTo(TRIES);
    assertThat(letter.get("reason").asString()).isEqualTo("IllegalStateException");
    assertThat(effects.numbers("recorder", key)).isEmpty();

    assertThat(replay(letter).getStatus().value()).isEqualTo(204);
    assertThat(effects.numbers("recorder", key)).containsExactly(7);

    refused(replay(letter), 404, "dead-letter.unknown");
    assertThat(effects.numbers("recorder", key)).containsExactly(7);
    assertRecordedOnce(letter);
  }

  @Test
  void anEventThatStillFailsStays() {
    String key = freshKey();
    publish(FACTS, List.of(message(key, 7, TRIES + 1)));
    JsonNode letter = awaitLetter("kafka", key);

    refused(replay(letter), 422, "dead-letter.still-fails");

    assertThat(letter("kafka", key)).isNotNull();
    assertThat(replay(letter).getStatus().value()).isEqualTo(204);
    assertThat(letter("kafka", key)).isNull();
  }

  @Test
  void anOldLetterIsNotForgottenBehindManyThatWereSettled() {
    String key = freshKey();
    publish(FACTS, List.of(message(key, 7, TRIES)));
    JsonNode letter = awaitLetter("kafka", key);

    IntStream.range(0, 1100)
        .parallel()
        .forEach(
            number -> dead.settle(DeadLetterTopics.name(FACTS.name(), "recorder"), freshKey()));

    assertThat(letter("kafka", key)).isNotNull();
    assertThat(replay(letter).getStatus().value()).isEqualTo(204);
  }

  @Test
  void aJobGoesBackToItsQueue() {
    String key = freshKey();
    String other = freshKey();
    enqueue(WORK, List.of(message(key, 3, TRIES), message(other, 4, TRIES)));
    JsonNode letter = awaitLetter("rabbit", key);
    awaitLetter("rabbit", other);

    assertThat(letter.get("target").asString()).isEqualTo(WORK.name());
    assertThat(letter.get("reason").asString()).isEqualTo("delivery_limit");
    assertThat(letter.get("tries").asInt()).isEqualTo(TRIES);
    assertThat(Instant.parse(letter.get("failedAt").asString()))
        .isAfter(Instant.now().minus(Duration.ofMinutes(2)));

    assertThat(replay(letter).getStatus().value()).isEqualTo(204);

    await().atMost(PATIENCE).until(() -> effects.numbers(WORK.name(), key).equals(List.of(3)));
    refused(replay(letter), 404, "dead-letter.unknown");
    assertRecordedOnce(letter);
    assertThat(letter("rabbit", other)).isNotNull();
    assertThat(effects.numbers(WORK.name(), other)).isEmpty();
  }

  @Test
  void onlyWhatTheSchemaNamesAsHarmlessIsShown() {
    String key = freshKey();
    publish(
        FACTS,
        List.of(
            new Message(
                key,
                "fact.noted",
                1,
                Map.of(
                    "number",
                    5,
                    "failures",
                    1000,
                    "phone",
                    "+15550100",
                    "forgotten",
                    "new field",
                    "lines",
                    List.of(Map.of("amount", "1.50", "name", "Ada")))),
            new Message(key + "s", "fact.noted", 1, Map.of("failures", 1000, "lines", "Ada")),
            new Message(key + "x", "fact.unheard", 1, Map.of("number", 5, "failures", 1000)),
            new Message(key + "y", "../fact.noted", 1, Map.of("number", 5, "failures", 1000))));

    assertThat(awaitLetter("kafka", key).get("data"))
        .isEqualTo(
            Envelope.JSON.readTree(
                """
                {"number":5,"failures":1000,"phone":"***","forgotten":"***",
                 "lines":[{"amount":"1.50","name":"***"}]}"""));
    assertThat(awaitLetter("kafka", key + "s").get("data"))
        .isEqualTo(Envelope.JSON.readTree("{\"failures\":1000,\"lines\":\"***\"}"));
    assertThat(awaitLetter("kafka", key + "x").get("data").asString()).isEqualTo("***");
    assertThat(awaitLetter("kafka", key + "y").get("data").asString()).isEqualTo("***");
  }

  @Test
  void aStrangeIdOrRequestIsRefused() {
    for (String id :
        List.of(
            "x",
            "kafka:commerce.fact.v1:" + UUID.randomUUID(),
            "kafka:__consumer_offsets:1",
            "rabbit:other.work:1",
            "rabbit:commerce.work:" + UUID.randomUUID())) {
      refused(replay(id, "because"), 404, "dead-letter.unknown");
    }
    for (String reason :
        new String[] {
          "",
          "  ",
          "ab",
          "     ",
          "line\\nbreak",
          "line\\u2028break",
          "\\u202eturned",
          "x".repeat(501)
        }) {
      refused(replay("x", reason), 400, "reason-missing");
    }
    refused(
        call(HttpMethod.GET, LIST + "?source=mail", platformAdministrator(), null),
        400,
        "source-unknown");
    refused(
        call(HttpMethod.GET, LIST + "?source=kafka&limit=101", platformAdministrator(), null),
        400,
        "limit-invalid");
  }

  @Test
  void theStaffOfAnOperatorSeesNothing() {
    String staff = LocalServices.identity().staff(LARKFIELD, "tenant-admin");
    refused(call(HttpMethod.GET, LIST + "?source=kafka", staff, null), 403, "platform.not-allowed");
    refused(
        call(HttpMethod.POST, LIST + "/x/replay", staff, "{\"reason\":\"because\"}"),
        403,
        "platform.not-allowed");
  }

  @Test
  void aBrokerThatIsAwayIsNamed() {
    LocalServices.pauseKafka();
    LocalServices.pauseRabbit();
    Instant start = Instant.now();

    refused(list("kafka"), 503, "broker-unavailable");
    refused(list("rabbit"), 503, "broker-unavailable");

    assertThat(Duration.between(start, Instant.now())).isLessThan(Duration.ofSeconds(14));
    joinAgainAfterALongPause();
  }

  private void assertRecordedOnce(JsonNode letter) {
    List<Map<String, Object>> entries =
        effects.inTenant(
            () ->
                database
                    .sql(
                        "select actor_id, actor_kind, role, action, reason,"
                            + " host(source_ip) as address from audit_entry where subject_id = ?")
                    .param(letter.get("id").asString())
                    .query()
                    .listOfRows());
    assertThat(entries)
        .containsExactly(
            Map.of(
                "actor_id", "test.person",
                "actor_kind", "USER",
                "role", "platform-admin",
                "action", "dead-letter.replay",
                "reason", "the cause is repaired",
                "address", "127.0.0.1"));
  }

  private JsonNode awaitLetter(String source, String key) {
    return await().atMost(PATIENCE).until(() -> letter(source, key), found -> found != null);
  }

  private JsonNode letter(String source, String key) {
    EntityExchangeResult<String> answer = list(source);
    assertThat(answer.getStatus().value()).isEqualTo(200);
    for (JsonNode letter : Envelope.JSON.readTree(answer.getResponseBody()).get("items")) {
      if (key.equals(letter.path("key").asString(null))) {
        return letter;
      }
    }
    return null;
  }

  private EntityExchangeResult<String> list(String source) {
    return call(
        HttpMethod.GET, LIST + "?limit=100&source=" + source, platformAdministrator(), null);
  }

  private EntityExchangeResult<String> replay(JsonNode letter) {
    return replay(letter.get("id").asString(), "the cause is repaired");
  }

  private EntityExchangeResult<String> replay(String id, String reason) {
    return call(
        HttpMethod.POST,
        LIST + "/" + id + "/replay",
        platformAdministrator(),
        "{\"reason\":\"" + reason + "\"}");
  }

  private EntityExchangeResult<String> call(
      HttpMethod method, String path, String token, String body) {
    var request =
        client
            .method(method)
            .uri(path)
            .headers(headers -> headers.setBearerAuth(token))
            .contentType(MediaType.APPLICATION_JSON);
    return (body == null ? request : request.body(body))
        .exchange()
        .expectBody(String.class)
        .returnResult();
  }

  private static String platformAdministrator() {
    return LocalServices.identity().withoutTenant("platform-admin");
  }

  private static void refused(EntityExchangeResult<String> answer, int status, String code) {
    assertThat(answer.getStatus().value()).isEqualTo(status);
    assertThat(answer.getResponseBody()).contains("urn:chargeline:problem:" + code);
  }
}
