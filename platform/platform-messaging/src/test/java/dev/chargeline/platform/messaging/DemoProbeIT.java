package dev.chargeline.platform.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.chargeline.platform.test.LocalServices;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.web.servlet.client.RestTestClient;

@ActiveProfiles("demo")
@AutoConfigureRestTestClient
class DemoProbeIT extends MessagingTest {

  private static final String OPS = "/api/commerce/v1/ops/";

  @Autowired private RestTestClient client;

  @ParameterizedTest
  @ValueSource(strings = {"kafka", "rabbit"})
  void aProbeLeavesTheOutboxAndIsSeenOnce(String destination) {
    UUID id = sent(destination, "hello", 0);

    awaitSent(List.of(id), PATIENCE);
    await().atMost(PATIENCE).until(() -> seen(id) == 1);
  }

  @ParameterizedTest
  @ValueSource(strings = {"kafka", "rabbit"})
  void aProbeThatFailsIsADeadLetterWithItsLabel(String destination) {
    String label = freshKey();
    sent(destination, label, 1000);

    await()
        .atMost(PATIENCE)
        .until(() -> call("GET", "dead-letters?source=" + destination, null).contains(label));
  }

  @Test
  void aProbeThatMakesNoSenseIsRefused() {
    assertThat(call("POST", "probes", "{\"destination\":\"mail\",\"label\":\"x\",\"failures\":0}"))
        .contains("destination-unknown");
    assertThat(call("POST", "probes", "{\"destination\":\"kafka\",\"failures\":0}"))
        .contains("probe-invalid");
    assertThat(
            call("POST", "probes", "{\"destination\":\"kafka\",\"label\":\"x\",\"failures\":1001}"))
        .contains("probe-invalid");
  }

  @Test
  void aMessageWithATextTheDatabaseCannotHoldIsRefused() {
    assertThat(
            call(
                "POST",
                "probes",
                "{\"destination\":\"kafka\",\"label\":\"a\\u0000b\",\"failures\":0}"))
        .contains("text-invalid");
  }

  private UUID sent(String destination, String label, int failures) {
    String body =
        Envelope.JSON.writeValueAsString(new DemoProbe.Probe(destination, label, failures));
    return Envelope.JSON.readValue(call("POST", "probes", body), DemoProbe.Sent.class).id();
  }

  private long seen(UUID id) {
    return database
        .sql("select count(*) from inbox_message where message_id = ?")
        .param(id)
        .query(Long.class)
        .single();
  }

  private String call(String method, String path, String body) {
    var request =
        client
            .method(org.springframework.http.HttpMethod.valueOf(method))
            .uri(OPS + path)
            .headers(
                headers ->
                    headers.setBearerAuth(LocalServices.identity().withoutTenant("platform-admin")))
            .contentType(MediaType.APPLICATION_JSON);
    EntityExchangeResult<String> answer =
        (body == null ? request : request.body(body))
            .exchange()
            .expectBody(String.class)
            .returnResult();
    return answer.getResponseBody();
  }
}
