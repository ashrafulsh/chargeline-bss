package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;

@ExtendWith(OutputCaptureExtension.class)
class ErasureIT extends CustomerTest {

  private Answer mira;

  @BeforeEach
  void somebodyKnown() {
    mira = customer(mira());
  }

  @Test
  void onlyAClosedCustomerIsErased() {
    Answer refused = erase("agent-supervisor", "Mira Thorne");

    assertThat(refused.status()).isEqualTo(409);
    assertThat(refused.problem()).isEqualTo("customer.not-closed");
  }

  @Test
  void theNameIsTypedAgain(CapturedOutput output) {
    closed(mira);

    Answer refused = erase("agent-supervisor", "Miraquella Overbrooke");

    assertThat(refused.status()).isEqualTo(422);
    assertThat(refused.problem()).isEqualTo("erasure.name-differs");
    assertThat(refused.body().toString()).doesNotContain("Overbrooke");
    assertThat(output.getAll()).doesNotContain("Overbrooke");
    assertThat(audited("customer.erase")).isZero();
  }

  @Test
  void onlyASupervisorErases() {
    closed(mira);

    for (String role : new String[] {"agent", "tenant-admin", "billing-operator", "auditor"}) {
      assertThat(erase(role, "Mira Thorne").status()).as(role).isEqualTo(403);
    }
  }

  @Test
  void afterItNothingLeadsToThePerson() {
    closed(mira);

    assertThat(erase("agent-supervisor", " Mira Thorne ").status()).isEqualTo(202);

    JsonNode left = customer(mira.id()).body();
    assertThat(left.get("name").asString()).isEqualTo("Erased customer");
    assertThat(left.has("birthDate")).isFalse();
    assertThat(left.has("document")).isFalse();
    assertThat(left.get("erasedAt").asString()).isNotEmpty();
    assertThat(left.get("contacts").valueStream())
        .hasSize(3)
        .allMatch(contact -> !contact.has("shown") && !contact.get("unreadable").asBoolean());
    assertThat(left.get("accounts")).hasSize(1);
    assertThat(
            agent(HttpMethod.POST, LOOKUPS, null, changes("{\"email\":\"mira@example.com\"}"))
                .body()
                .get("items"))
        .isEmpty();
    assertThat(
            owner()
                .queryForObject(
                    """
                    select count(*) from contact_point
                     where tenant_id = ? and (value_enc is not null or token is not null)
                    """,
                    Long.class,
                    operator))
        .isZero();
    assertThat(audited("customer.erase")).isEqualTo(1);
    assertThat(
            inside(
                () ->
                    database
                        .sql(
                            """
                            select count(*) from audit_entry
                             where concat(before, after, reason) ilike '%thorne%'
                            """)
                        .query(Long.class)
                        .single()))
        .isZero();
    assertThat(erase("agent-supervisor", "Erased customer").problem()).isEqualTo("customer.erased");
  }

  @Test
  void theOtherServicesHearOfIt() {
    closed(mira);
    erase("agent-supervisor", "Mira Thorne");

    await()
        .atMost(Duration.ofSeconds(60))
        .untilAsserted(
            () -> {
              var events = events(operator);
              assertThat(events).isNotEmpty();
              assertThat(
                      JSON.readTree(events.getLast().value()).at("/data/customerName").asString())
                  .isEqualTo("Erased customer");
            });
  }

  private Answer erase(String role, String name) {
    return call(
        role,
        HttpMethod.POST,
        CUSTOMERS + "/" + mira.id() + "/erasure",
        null,
        JSON.createObjectNode().put("reason", "CUSTOMER_ASKED").put("displayName", name));
  }
}
