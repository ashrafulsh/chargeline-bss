package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.sandbox.domain.Command;
import org.junit.jupiter.api.Test;

class EngineIT extends FulfilmentCase {

  private static final String TASKS =
      "select kind || ' ' || state || ' ' || attempts from order_task order by order_id, place";

  @Test
  void anOrderForALineFinishesByItself() {
    Answer order = ordered(newLineOf(field20));
    itIs("2027-01-10T09:05:00Z");

    settle();

    assertThat(state(readOrder(order))).isEqualTo("COMPLETED");
    assertThat(rows(TASKS))
        .containsExactly(
            "RESERVE_RESOURCES DONE 0",
            "CREATE_SUBSCRIPTION DONE 0",
            "NETWORK_ACTIVATE DONE 1",
            "CONFIRM_ACTIVE DONE 0",
            "NOTIFY DONE 0");
    Answer line = lineOf(order);
    assertThat(state(line)).isEqualTo("ACTIVE");
    assertThat(line.body().get("activatedAt").asString()).isEqualTo("2027-01-10T09:05:00Z");
    assertThat(line.body().get("applying").asBoolean()).isFalse();
    assertThat(texts(line, "history", "version", "action", "actor"))
        .containsExactly("3 ACTIVATE test.person", "2 ACCEPT test.person", "1 CREATE test.person");
    assertThat(network.line(line.id()).orElseThrow())
        .satisfies(
            there -> {
              assertThat(there.msisdn()).isEqualTo(line.body().get("number").asString());
              assertThat(there.profile()).isEqualTo("MB-50");
              assertThat(there.barred()).isEqualTo(Command.Barred.NONE);
            });
    assertThat(network.received()).allMatch(Command::emergencyAlwaysAllowed);
  }

  @Test
  void aLostAnswerIsAskedForAndTheLineIsActivatedOnce() {
    Answer order = ordered(newLineOf(field20, endingOn(97)));

    settle();

    assertThat(state(readOrder(order))).isEqualTo("COMPLETED");
    assertThat(network.kinds()).containsExactly("ACTIVATE");
    assertThat(rows("select state || ' ' || attempts from order_task where kind like 'NET%'"))
        .containsExactly("DONE 1");
  }

  @Test
  void aNetworkThatIsSilentTwiceHearsTheSameCommandThreeTimes() {
    Answer order = ordered(newLineOf(field20, endingOn(98)));

    settle();

    assertThat(state(readOrder(order))).isEqualTo("COMPLETED");
    assertThat(network.received()).hasSize(3).containsOnly(network.received().getFirst());
    assertThat(rows("select state || ' ' || attempts from order_task where kind like 'NET%'"))
        .containsExactly("DONE 3");
  }

  @Test
  void aRefusalGoesToAPersonAtOnce() {
    Answer order = ordered(newLineOf(field20, endingOn(99)));

    settle();

    assertThat(state(readOrder(order))).isEqualTo("IN_PROGRESS");
    assertThat(network.kinds()).containsExactly("ACTIVATE");
    assertThat(rows("select code || ' ' || state || ' ' || (due_at - opened_at) from fallout_case"))
        .containsExactly("NET-409-NUMBER OPEN 04:00:00");
  }

  @Test
  void aNetworkThatStaysSilentGoesToAPersonAfterSixTries() {
    network.isSilent(true);
    ordered(newLineOf(field20));

    settle();

    assertThat(rows("select code from fallout_case")).containsExactly("TECH-EXHAUSTED");
    assertThat(rows("select state || ' ' || failures from order_task where kind like 'NET%'"))
        .containsExactly("FAILED 6");
  }
}
