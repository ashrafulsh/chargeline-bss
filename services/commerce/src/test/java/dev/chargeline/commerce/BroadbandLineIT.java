package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.sandbox.domain.Command.Barred;
import dev.chargeline.sandbox.domain.Line;
import org.junit.jupiter.api.Test;

class BroadbandLineIT extends DrivenCase {

  private static final String ASKED = "{\"reason\":\"CUSTOMER\"}";

  @Test
  void aBroadbandLineLivesByItsAccess() {
    String fibre = offer("LK-FIB-250", "BROADBAND");
    Answer order = ordered(wish("ADD").put("offeringVersionId", fibre).put("accessRef", "FTTH-7"));
    settle();
    Answer line = lineOf(order);
    assertThat(state(line)).isEqualTo("ACTIVE");
    assertThat(network.active())
        .singleElement()
        .extracting(Line::accessRef, Line::msisdn, Line::supi, Line::barred)
        .containsExactly("FTTH-7", null, null, Barred.NONE);

    line = act(line, "suspend", ASKED);
    settle();
    assertThat(network.active()).singleElement().extracting(Line::barred).isEqualTo(Barred.ALL);

    line = act(line, "resume", ASKED);
    settle();
    assertThat(network.active()).singleElement().extracting(Line::barred).isEqualTo(Barred.NONE);

    assertThat(state(act(line, "terminate", "{}"))).isEqualTo("TERMINATED");
    assertThat(network.active()).isEmpty();
    assertThat(network.kinds()).containsExactly("ACTIVATE", "SET_STATE", "SET_STATE", "DEACTIVATE");
  }
}
