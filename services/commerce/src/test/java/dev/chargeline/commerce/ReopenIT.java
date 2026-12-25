package dev.chargeline.commerce;

import static dev.chargeline.commerce.ParentCycleIT.together;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

class ReopenIT extends OrderTest {

  @Test
  void aNewOrderOpensTheAccountAgain() {
    act(line(), "terminate", "{}");
    assertThat(state(account(account))).isEqualTo("FINAL_BILLING");

    ordered(newLineOf(field20));

    assertThat(state(account(account))).isEqualTo("OPEN");
  }

  @RepeatedTest(50)
  void anOrderAndTheEndOfTheAccountAtTheSameMoment() throws InterruptedException {
    changeAccount(account(account), "{\"state\":\"FINAL_BILLING\"}");
    Answer draft = previewed(newLineOf(field20));
    Answer read = account(account);

    List<Answer> answers =
        together(List.of(() -> submit(draft), () -> changeAccount(read, "{\"state\":\"CLOSED\"}")));

    if (answers.getFirst().status() == 202) {
      assertThat(answers.getLast().status()).isEqualTo(412);
      assertThat(state(account(account))).isEqualTo("OPEN");
    } else {
      assertThat(answers.getFirst().problem()).isEqualTo("account.closed");
      assertThat(answers.getLast().status()).isEqualTo(200);
      assertThat(count("select count(*) from order_task")).isZero();
    }
  }
}
