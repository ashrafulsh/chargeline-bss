package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "chargeline.notifications.enabled=false")
class MessagesOffIT extends DrivenCase {

  @Test
  void anOrderIsDoneWithoutAMessage() {
    Answer order = ordered(newLineOf(field20));
    settle();

    assertThat(lineOf(order).status()).isEqualTo(200);
    assertThat(rows("select state from order_task where kind = 'NOTIFY'")).containsExactly("DONE");
    assertThat(rows("select type from notification")).isEmpty();
  }
}
