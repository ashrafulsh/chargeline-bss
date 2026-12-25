package dev.chargeline.commerce;

import static dev.chargeline.commerce.ParentCycleIT.together;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

class LastLineIT extends OrderTest {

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
    TestNetwork.of(operator).decides(command -> TestNetwork.Fate.LOST);
    Answer waiting = ordered(newLineOf(field20));
    work();
    assertThat(count("select count(*) from subscription where state = 'PENDING_ACTIVE'")).isOne();
    assertThat(state(account(account))).isEqualTo("OPEN");

    Answer cancelled = agent(HttpMethod.POST, ORDERS + "/" + waiting.id() + "/cancel", null, null);
    assertThat(cancelled.status()).isEqualTo(202);
    TestNetwork.of(operator).isLikeTheSandbox();
    settle();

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
