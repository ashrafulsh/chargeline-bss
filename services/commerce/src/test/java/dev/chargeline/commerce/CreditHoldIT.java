package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

class CreditHoldIT extends OrderTest {

  private static final String REASON = "{\"reason\":\"Pays the open bill today\"}";

  @BeforeEach
  void theDayOfTheExample() {
    itIs("2027-01-16T10:00:00Z");
  }

  @Test
  void anOrderOverTheLimitWaitsUntilASupervisorLetsItGo() {
    owes(account, "190.00");
    Answer held = ordered(newLineOf(field20));
    assertThat(state(held)).isEqualTo("HELD");
    assertThat(held.body().get("holdReason").asString()).isEqualTo("CREDIT");
    assertThat(now(held)).isEqualTo("10.32 12.38");
    String release = ORDERS + "/" + held.id() + "/release";

    assertThat(agent(HttpMethod.POST, release, held.tag(), REASON).status()).isEqualTo(403);
    assertThat(supervisor(HttpMethod.POST, release, "\"1\"", REASON).status()).isEqualTo(412);
    assertThat(supervisor(HttpMethod.POST, release, held.tag(), "{}").status()).isEqualTo(400);
    for (String reason : List.of("", "  ", "x".repeat(501))) {
      Answer refused =
          supervisor(
              HttpMethod.POST, release, "\"1\"", JSON.createObjectNode().put("reason", reason));
      assertThat(refused.problem()).isEqualTo("reason-invalid");
      assertThat(refused.status()).isEqualTo(422);
    }
    Answer released = supervisor(HttpMethod.POST, release, held.tag(), REASON);

    assertThat(released.status()).isEqualTo(200);
    assertThat(state(released)).isEqualTo("ACKNOWLEDGED");
    assertThat(released.body().has("holdReason")).isFalse();
    assertThat(
            count(
                "select count(*) from audit_entry where action = 'order.release' and reason = ?",
                "Pays the open bill today"))
        .isEqualTo(1);
    assertThat(
            count(
                "select count(*) from outbox_event where type = 'order.state-changed'"
                    + " and tenant_id = ?",
                operator))
        .isEqualTo(2);
  }

  @Test
  void theLimitItselfIsStillGood() {
    owes(account, "187.62");

    assertThat(state(ordered(newLineOf(field20)))).isEqualTo("ACKNOWLEDGED");
  }

  @Test
  void whoOwesTooMuchMayStillGiveALineBack() {
    Answer line = line();
    owes(account, "250.00");

    assertThat(state(ordered(change("DELETE", line)))).isEqualTo("ACKNOWLEDGED");
  }
}
