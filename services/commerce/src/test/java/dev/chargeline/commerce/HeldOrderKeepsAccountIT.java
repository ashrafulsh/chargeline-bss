package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class HeldOrderKeepsAccountIT extends OrderTest {

  @Test
  void anAccountWithAWaitingOrderStaysOpenWhenItsLastLineEnds() {
    Answer old = line();
    owes(account, "199.00");
    assertThat(state(ordered(newLineOf(field20)))).isEqualTo("HELD");

    assertThat(state(act(old, "terminate", "{}"))).isEqualTo("TERMINATED");

    assertThat(state(account(account))).isEqualTo("OPEN");
    Answer refused = changeAccount(account(account), "{\"state\":\"FINAL_BILLING\"}");
    assertThat(refused.status()).isEqualTo(409);
    assertThat(refused.problem()).isEqualTo("account.has-line");
  }
}
