package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.commerce.TestNetwork.Fate;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

class StateOrderIsFinalIT extends DrivenCase {

  @Test
  void nobodyTakesAStateOrderBack() {
    Answer line = line();
    network.decides(command -> Fate.LOST);
    act("agent-supervisor", line, "suspend", "{\"reason\":\"FRAUD\"}");
    Answer order = newest();

    for (String role : new String[] {"agent", "agent-supervisor", "order-operator"}) {
      Answer refused = cancel(role, order);
      assertThat(refused.status()).as(role).isEqualTo(409);
      assertThat(refused.problem()).isEqualTo("order.state-order");
    }
    settle();
    Answer refused = repair(openCase(), repair("ROLL_BACK"));
    assertThat(refused.status()).isEqualTo(409);
    assertThat(refused.problem()).isEqualTo("order.state-order");
    assertThat(read(line).body().get("reasons").toString()).isEqualTo("[\"FRAUD\"]");
    assertThat(act(read(line), "resume", "{\"reason\":\"FRAUD\"}").status()).isEqualTo(403);
    assertThat(act(read(line), "resume", "{\"reason\":\"DUNNING\"}").status()).isEqualTo(403);
  }

  @Test
  void markedDoneTheNetworkIsBelieved() {
    Answer line = line();
    network.decides(command -> Fate.ANSWER_LOST);
    network.isSilent(true);
    act("agent-supervisor", line, "suspend", "{\"reason\":\"FRAUD\"}");
    settle();

    repaired(repair("MARK_DONE").put("reference", "NOC-4471"));

    assertThat(state(newest())).isEqualTo("COMPLETED");
    assertThat(
            rows(
                "select net_barred || ' ' || (net_seq = sent_seq) from subscription where id = '"
                    + line.id()
                    + "'"))
        .containsExactly("ALL true");
    assertThat(read(line).body().get("applying").asBoolean()).isFalse();
  }

  private Answer newest() {
    String id =
        rows("select order_id::text from product_order_item where action = 'SET_STATE'").getFirst();
    return agent(HttpMethod.GET, ORDERS + "/" + id, null, null);
  }
}
