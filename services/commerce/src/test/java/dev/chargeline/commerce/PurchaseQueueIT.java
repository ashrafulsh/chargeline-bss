package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ObjectNode;

class PurchaseQueueIT extends FulfilmentCase {

  @Test
  void theWorkerOfTheQueueAsksTheWallet() {
    account = open(mira.id(), prepaid()).id();
    ObjectNode terms = PrepaidCase.withAStartPrice(terms("20.00"), "9.99");
    String pocket = publish(save(create("LK-PRE-10", "PREPAID"), terms)).id();

    Answer order = ordered(newLineOf(pocket));
    settle();

    assertThat(state(readOrder(order))).isEqualTo("COMPLETED");
    assertThat(TestCharging.of(operator).paid()).hasSize(1);
  }
}
