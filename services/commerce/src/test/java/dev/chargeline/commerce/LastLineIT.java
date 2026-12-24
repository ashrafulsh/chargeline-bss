package dev.chargeline.commerce;

import static dev.chargeline.commerce.ParentCycleIT.together;
import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.commerce.application.Subscriptions;
import dev.chargeline.commerce.application.Subscriptions.NewLine;
import dev.chargeline.commerce.application.Subscriptions.Person;
import dev.chargeline.commerce.domain.LineRules.Parts;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class LastLineIT extends LineTest {

  @Autowired private Subscriptions lines;

  @Test
  void theAccountGetsItsFinalBillWithTheEndOfItsLastLine() {
    Answer one = line();
    Answer two = line();

    act(one, "terminate", "{}");
    assertThat(state(account(account))).isEqualTo("OPEN");
    act(two, "terminate", "{}");
    assertThat(state(account(account))).isEqualTo("FINAL_BILLING");
    assertThat(account(account).tag()).isEqualTo("\"2\"");
    assertThat(audited("account.change")).isEqualTo(1);
  }

  @RepeatedTest(5)
  void theLastTwoEndAtTheSameMoment() throws InterruptedException {
    Answer one = line();
    Answer two = line();

    assertThat(
            together(
                List.of(
                    () -> act(one, "terminate", "{}").status(),
                    () -> act(two, "terminate", "{}").status())))
        .containsExactly(200, 200);
    assertThat(state(account(account))).isEqualTo("FINAL_BILLING");
  }

  @Test
  void aLineThatNeverWorkedIsNoReasonToStayOpen() {
    Person agent = new Person("test.person", null);
    Parts parts = new Parts(UUID.fromString(heldNumber()), UUID.fromString(freeCard()), null);
    NewLine wanted = new NewLine(UUID.fromString(account), UUID.fromString(field20), parts);
    UUID waiting = inside(() -> lines.accept(wanted, agent)).line().id();
    assertThat(state(account(account))).isEqualTo("OPEN");

    inside(() -> lines.cancel(waiting, agent));

    assertThat(state(account(account))).isEqualTo("FINAL_BILLING");
    assertThat(count("select count(*) from msisdn where state = 'AVAILABLE'")).isEqualTo(5);
    assertThat(count("select count(*) from sim_card where state = 'AVAILABLE'")).isEqualTo(5);
    assertThat(
            count(
                "select count(*) from outbox_event where type like 'subscription.%'"
                    + " and tenant_id = ?",
                operator))
        .isZero();
  }

  @Test
  void aNewLineOpensTheAccountAgain() {
    act(line(), "terminate", "{}");

    line();

    assertThat(state(account(account))).isEqualTo("OPEN");
  }

  @Test
  void staffCannotSettleAnAccountThatHasOrHadALine() {
    Answer line = line();
    Answer refused = changeAccount(account(account), "{\"state\":\"FINAL_BILLING\"}");
    assertThat(refused.status()).isEqualTo(409);
    assertThat(refused.problem()).isEqualTo("account.has-line");

    act(line, "terminate", "{}");
    refused = changeAccount(account(account), "{\"state\":\"CLOSED\"}");
    assertThat(refused.status()).isEqualTo(409);
    assertThat(refused.problem()).isEqualTo("account.not-settled");
  }

  @Test
  void aClosedAccountGetsNoLine() {
    changeAccount(
        changeAccount(account(account), "{\"state\":\"FINAL_BILLING\"}"), "{\"state\":\"CLOSED\"}");

    Answer refused = newLine(account, field20);

    assertThat(refused.status()).isEqualTo(409);
    assertThat(refused.problem()).isEqualTo("account.closed");
  }
}
