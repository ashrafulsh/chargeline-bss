package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class NetworkAwayIT extends FulfilmentCase {

  @Test
  void withoutAWayToTheNetworkNoLineWorks() {
    network.isSilent(true);
    Answer order = ordered(newLineOf(field20));

    settle();

    Answer line = lineOf(order);
    assertThat(state(line)).isEqualTo("PENDING_ACTIVE");
    assertThat(line.body().has("activatedAt")).isFalse();
    assertThat(
            count(
                "select count(*) from outbox_event where type like 'subscription.%'"
                    + " and tenant_id = ?",
                operator))
        .isZero();
  }
}
