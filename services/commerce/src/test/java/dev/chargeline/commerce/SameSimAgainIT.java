package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.commerce.TestNetwork.Fate;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ObjectNode;

class SameSimAgainIT extends DrivenCase {

  @Test
  void aCardOfACancelledOrderWorksInTheNext() {
    ObjectNode wish = newLineOf(field20);
    network.decides(command -> Fate.ANSWER_LOST);
    Answer first = ordered(wish.deepCopy());
    work();
    driveAll();
    assertThat(network.active()).hasSize(1);

    assertThat(cancel(first).status()).isEqualTo(202);
    network.isLikeTheSandbox();
    settle();
    assertThat(orderState(first)).isEqualTo("CANCELLED");
    assertThat(network.active()).isEmpty();

    Answer second = ordered(wish.deepCopy());
    settle();

    assertThat(orderState(second)).isEqualTo("COMPLETED");
    assertThat(state(lineOf(second))).isEqualTo("ACTIVE");
    assertThat(network.active()).hasSize(1);
    assertThat(count("select count(*) from fallout_case")).isZero();
  }
}
