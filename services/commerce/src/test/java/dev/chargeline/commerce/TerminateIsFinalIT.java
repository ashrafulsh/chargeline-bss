package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.commerce.TestNetwork.Fate;
import dev.chargeline.commerce.application.LineKeeper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class TerminateIsFinalIT extends DrivenCase {

  @Autowired private LineKeeper keeper;

  @Test
  void aTerminationThatBeganOnlyGoesForward() {
    Answer line = line();
    network.decides(command -> Fate.LOST);
    Answer order = ordered(change("DELETE", line));
    settle();
    assertThat(rows("select code from fallout_case")).containsExactly("TECH-EXHAUSTED");

    assertThat(cancel(order).problem()).isEqualTo("order.past-point-of-no-return");
    Answer refused = repair(openCase(), repair("ROLL_BACK"));
    assertThat(refused.status()).isEqualTo(409);
    assertThat(refused.problem()).isEqualTo("order.past-point-of-no-return");

    network.isLikeTheSandbox();
    repaired(repair("RETRY"));
    assertThat(orderState(order)).isEqualTo("COMPLETED");
    assertThat(state(read(line))).isEqualTo("TERMINATED");
    assertThat(network.active()).isEmpty();
  }

  @Test
  void anAnswerThatIsLostEndsTheLineOnBothSides() {
    Answer order = ordered(newLineOf(field20, endingOn(97)));
    settle();
    Answer line = lineOf(order);

    Answer ended = act(line, "terminate", "{}");

    assertThat(state(ended)).isEqualTo("TERMINATED");
    assertThat(network.active()).isEmpty();
    assertThat(network.kinds()).containsExactly("ACTIVATE", "DEACTIVATE");
  }

  @Test
  void anEndOnADayCanBeTakenBackUntilThen() {
    Answer line = line();
    int before = network.received().size();
    Answer ending = act(line, "terminate", "{\"on\":\"2027-01-20\"}");
    assertThat(state(ending)).isEqualTo("PENDING_TERMINATE");

    Answer kept = act(ending, "terminate/withdraw", null);
    assertThat(state(kept)).isEqualTo("ACTIVE");
    assertThat(network.received()).hasSize(before);
    assertThat(
            rows(
                "select r.state from product_order r join product_order_item i"
                    + " on i.order_id = r.id where i.action = 'DELETE'"))
        .containsExactly("CANCELLED");

    act(kept, "terminate", "{\"on\":\"2027-01-20\"}");
    itIs("2027-01-20T22:59:59Z");
    keeper.work();
    settle();
    assertThat(network.received()).hasSize(before);
    itIs("2027-01-20T23:00:00Z");
    keeper.work();
    settle();
    assertThat(state(read(line))).isEqualTo("TERMINATED");
    assertThat(read(line).body().get("terminatedAt").asString()).isEqualTo("2027-01-20T23:00:00Z");
    assertThat(network.active()).isEmpty();
  }
}
