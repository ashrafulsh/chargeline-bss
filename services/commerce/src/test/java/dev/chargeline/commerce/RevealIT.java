package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import tools.jackson.databind.node.ObjectNode;

class RevealIT extends CustomerTest {

  private Answer mira;

  @BeforeEach
  void somebodyWithSecrets() {
    mira = customer(mira());
  }

  @Test
  void aSupervisorReadsOneValueWithAReason() {
    assertThat(value("BIRTH_DATE", null)).isEqualTo("1990-04-12");
    assertThat(value("DOCUMENT", null)).isEqualTo("L01X00T47");
    assertThat(value("CONTACT", contact(0))).isEqualTo("Mira@example.com");
    assertThat(value("CONTACT", contact(1))).isEqualTo("+9995550100");
    assertThat(value("CONTACT", contact(2))).isEqualTo("Harbour Lane 7\n20457 Fieldport\nDE");

    List<String> entries =
        inside(
            () ->
                database
                    .sql(
                        """
                        select reason || ' ' || after::text from audit_entry
                         where action = 'customer.reveal' order by seq limit 10
                        """)
                    .query(String.class)
                    .list());
    assertThat(entries).hasSize(5);
    assertThat(entries.getFirst()).startsWith("IDENTITY_CHECK").contains("BIRTH_DATE");
    assertThat(withoutChance(String.join("\n", entries)))
        .doesNotContain("1990")
        .doesNotContainIgnoringCase("mira@")
        .doesNotContain("L01X");
  }

  @Test
  void theAnswerIsKeptNowhere() {
    client
        .post()
        .uri(CUSTOMERS + "/" + mira.id() + "/reveal")
        .headers(headers -> headers.setBearerAuth(as("agent-supervisor")))
        .header("Idempotency-Key", "kept")
        .contentType(MediaType.APPLICATION_JSON)
        .body(asked("BIRTH_DATE", null).toString())
        .exchange()
        .expectStatus()
        .isOk()
        .expectHeader()
        .value(HttpHeaders.CACHE_CONTROL, rule -> assertThat(rule).contains("no-store"));

    List<String> kept =
        inside(
            () ->
                database
                    .sql("select key || ' ' || headers || ' ' || body from idempotency_record")
                    .query(String.class)
                    .list());
    assertThat(kept).hasSize(1);
    assertThat(withoutChance(kept.getFirst())).contains("Mira Thorne").doesNotContain("1990");
  }

  @Test
  void whatIsNotThereIsNotFound() {
    String tobias = customer(person("Tobias Wren")).id();

    assertThat(reveal(tobias, "BIRTH_DATE", null).status()).isEqualTo(404);
    assertThat(reveal(tobias, "CONTACT", contact(0)).status()).isEqualTo(404);
    assertThat(reveal(mira.id(), "CONTACT", null).status()).isEqualTo(422);
    assertThat(audited("customer.reveal")).isZero();
  }

  @Test
  void anAgentCannotReveal() {
    assertThat(
            agent(
                    HttpMethod.POST,
                    CUSTOMERS + "/" + mira.id() + "/reveal",
                    null,
                    asked("BIRTH_DATE", null))
                .status())
        .isEqualTo(403);
  }

  @Test
  void oneHourHasThirtyEvenWhenAllAskAtOnce() throws InterruptedException {
    List<Callable<Integer>> calls =
        Collections.nCopies(35, () -> reveal(mira.id(), "BIRTH_DATE", null).status());

    List<Integer> answers = ParentCycleIT.together(calls);

    assertThat(answers).filteredOn(status -> status == 200).hasSize(30);
    assertThat(answers).filteredOn(status -> status == 429).hasSize(5);
    assertThat(reveal(mira.id(), "DOCUMENT", null).problem()).isEqualTo("reveal.limit");
    assertThat(audited("customer.reveal")).isEqualTo(30);

    owner()
        .update(
            "update audit_entry set at = at - interval '1 hour' where tenant_id = ? and action = ?",
            operator,
            "customer.reveal");
    assertThat(reveal(mira.id(), "DOCUMENT", null).status()).isEqualTo(200);
  }

  private String value(String field, String contact) {
    Answer revealed = reveal(mira.id(), field, contact);
    assertThat(revealed.status()).as(String.valueOf(revealed.body())).isEqualTo(200);
    return revealed.body().get("value").asString();
  }

  private Answer reveal(String customer, String field, String contact) {
    return supervisor(
        HttpMethod.POST, CUSTOMERS + "/" + customer + "/reveal", null, asked(field, contact));
  }

  private String contact(int position) {
    return mira.body().at("/contacts/" + position + "/id").asString();
  }

  private static ObjectNode asked(String field, String contact) {
    ObjectNode body = JSON.createObjectNode().put("field", field).put("reason", "IDENTITY_CHECK");
    return contact == null ? body : body.put("contactId", contact);
  }
}
