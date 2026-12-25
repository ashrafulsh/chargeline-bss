package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.commerce.TestNetwork.Fate;
import dev.chargeline.sandbox.domain.Command.Kind;
import org.junit.jupiter.api.Test;

class SlowActivateIT extends DrivenCase {

  @Test
  void anActivationThatComesAfterItsCancelDoesNothing() {
    network.decides(command -> command.kind() == Kind.ACTIVATE ? Fate.HELD : Fate.HEARD);
    Answer order = ordered(newLineOf(field20));
    work();
    driveAll();
    assertThat(network.held()).isEqualTo(1);

    assertThat(cancel(order).status()).isEqualTo(202);
    settle();
    assertThat(orderState(order)).isEqualTo("CANCELLED");
    assertThat(network.kinds()).containsExactly("ACTIVATE", "DEACTIVATE");

    assertThat(network.release()).extracting(answer -> answer.code()).containsOnly("NET-409-OLDER");
    assertThat(network.active()).isEmpty();
    assertThat(count("select count(*) from msisdn where state = 'ASSIGNED'")).isZero();
    assertThat(count("select count(*) from sim_card where state = 'ASSIGNED'")).isZero();
  }
}
