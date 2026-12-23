package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.chargeline.platform.test.LocalServices;
import java.time.Duration;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.test.web.servlet.client.RestTestClient.ResponseSpec;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@ContextConfiguration(initializers = LocalServices.class)
class NoticeFlowIT {

  private static final String NOTICES = "/api/commerce/v1/notices";
  private static final Duration AFTER_AN_OUTAGE = Duration.ofSeconds(40);

  @Autowired private RestTestClient client;
  @Autowired private JdbcClient database;
  @Autowired private KafkaAdmin kafkaAdmin;

  @AfterEach
  void bringEverythingBack() {
    LocalServices.resumeAll();
  }

  @Test
  void postedNoticeIsDeliveredWithinFiveSeconds() {
    UUID id = postedId("Planned work on Sunday");

    awaitDelivery(id, Duration.ofSeconds(5));
    assertThat(shownAsDelivered(id)).isTrue();
  }

  @Test
  void markupIsKeptAsPlainText() {
    UUID id = postedId("<script>alert(1)</script>");

    assertThat(
            database
                .sql("select body from service_notice where id = ?")
                .param(id)
                .query(String.class)
                .single())
        .isEqualTo("<script>alert(1)</script>");
  }

  @ParameterizedTest
  @CsvSource({
    "281, urn:chargeline:problem:body.too-long",
    "0, urn:chargeline:problem:body.empty",
  })
  void refusedNoticeGivesAProblemAndStoresNothing(int length, String type) {
    long before = storedNotices();

    post(Map.of("body", "x".repeat(length)))
        .expectStatus()
        .isBadRequest()
        .expectHeader()
        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
        .expectBody()
        .jsonPath("$.type")
        .isEqualTo(type);

    assertThat(storedNotices()).isEqualTo(before);
  }

  @Test
  void oversizedRequestIsRefusedBeforeItIsRead() {
    post(Map.of("body", "x".repeat(100_000)))
        .expectStatus()
        .isBadRequest()
        .expectBody()
        .jsonPath("$.type")
        .doesNotExist();
  }

  @Test
  void numberIsNotTakenForText() {
    post(Map.of("body", 42)).expectStatus().isBadRequest();
  }

  @Test
  void noticeWaitsWhileKafkaIsAwayAndGoesOutAfterwards() {
    LocalServices.pauseKafka();
    UUID id = postedId("Sent during a broker outage");

    await()
        .during(Duration.ofSeconds(3))
        .atMost(Duration.ofSeconds(5))
        .until(() -> !shownAsDelivered(id));
    LocalServices.resumeAll();

    awaitDelivery(id, AFTER_AN_OUTAGE);
  }

  @Test
  void lostTopicIsMadeAgain() {
    LocalServices.deleteTopic(kafkaAdmin, "commerce.notice.v0");

    awaitDelivery(postedId("Sent to a broker that forgot the topic"), AFTER_AN_OUTAGE);
  }

  @Test
  void databaseOutageGivesAProblemAndRecoversAlone() {
    LocalServices.pausePostgres();

    post(Map.of("body", "Sent during a database outage"))
        .expectStatus()
        .isEqualTo(503)
        .expectHeader()
        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
        .expectBody()
        .jsonPath("$.type")
        .isEqualTo("urn:chargeline:problem:database-unavailable");
    probe("readiness").expectStatus().isEqualTo(503);
    probe("liveness").expectStatus().isOk();

    LocalServices.resumeAll();
    await().atMost(AFTER_AN_OUTAGE).untilAsserted(() -> probe("readiness").expectStatus().isOk());
    awaitDelivery(postedId("Sent after a database outage"), AFTER_AN_OUTAGE);
  }

  private ResponseSpec probe(String name) {
    return client.get().uri("/actuator/health/" + name).exchange();
  }

  private ResponseSpec post(Map<String, ?> notice) {
    return client
        .post()
        .uri(NOTICES)
        .contentType(MediaType.APPLICATION_JSON)
        .body(notice)
        .exchange();
  }

  private UUID postedId(String body) {
    record Created(UUID id) {}
    return post(Map.of("body", body))
        .expectStatus()
        .isCreated()
        .expectBody(Created.class)
        .returnResult()
        .getResponseBody()
        .id();
  }

  private void awaitDelivery(UUID id, Duration limit) {
    await().atMost(limit).until(() -> deliveries(id) == 1);
  }

  private long deliveries(UUID id) {
    return database
        .sql("select count(*) from notice_delivery where notice_id = ?")
        .param(id)
        .query(Long.class)
        .single();
  }

  private long storedNotices() {
    return database.sql("select count(*) from service_notice").query(Long.class).single();
  }

  private boolean shownAsDelivered(UUID id) {
    record Shown(UUID id, boolean delivered) {}
    Shown[] shown =
        client
            .get()
            .uri(NOTICES)
            .exchange()
            .expectStatus()
            .isOk()
            .expectBody(Shown[].class)
            .returnResult()
            .getResponseBody();
    return Arrays.stream(shown)
        .filter(notice -> notice.id().equals(id))
        .findFirst()
        .orElseThrow()
        .delivered();
  }
}
