package dev.chargeline.platform.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.chargeline.platform.test.LocalServices;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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

  private String browser = "203.0.113.7";

  @ParameterizedTest
  @ValueSource(strings = {"kafka", "rabbit"})
  void aProbeLeavesTheOutboxAndIsSeenOnce(String destination) {
    UUID id = sent(destination, "hello", 0);

    awaitSent(List.of(id), PATIENCE);
    await().atMost(PATIENCE).until(() -> seen(id) == 1);
    assertThat(labelAndAddress(id)).containsExactly("hello 203.0.113.7");
  }

  @ParameterizedTest
  @CsvSource({"nowhere, hello", "fe80::1%eth0, hello fe80::1", "2001:DB8:0::1, hello 2001:db8::1"})
  void anAddressThatIsNoneStopsNothing(String address, String kept) {
    browser = address;
    UUID id = sent("kafka", "hello", 0);

    assertThat(labelAndAddress(id)).containsExactly(kept);
  }

  private List<String> labelAndAddress(UUID probe) {
    return effects.inTenant(
        () ->
            database
                .sql(
                    "select concat_ws(' ', after ->> 'label', host(source_ip)) from audit_entry"
                        + " where action = 'probe.send' and subject_id = ?")
                .param(probe.toString())
                .query(String.class)
                .list());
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
            .header("X-Forwarded-For", browser)
            .contentType(MediaType.APPLICATION_JSON);
    EntityExchangeResult<String> answer =
        (body == null ? request : request.body(body))
            .exchange()
            .expectBody(String.class)
            .returnResult();
    return answer.getResponseBody();
  }
}
