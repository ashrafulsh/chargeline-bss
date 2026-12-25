package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.commerce.TestNetwork.Fate;
import dev.chargeline.sandbox.domain.Command;
import dev.chargeline.sandbox.domain.Command.Barred;
import dev.chargeline.sandbox.domain.Command.Kind;
import dev.chargeline.sandbox.domain.Line;
import org.junit.jupiter.api.Test;

class ChangeNumberRepairIT extends DrivenCase {

  private static final String ASKED = "{\"reason\":\"CUSTOMER\"}";

  @Test
  void aRefusedNumberIsExchangedAndTheOrderCompletes() {
    Answer order = ordered(newLineOf(field20, endingOn(99)));
    settle();
    String other = idOf(endingOn(12));

    repaired(repair("CHANGE_NUMBER").put("msisdnId", other));

    assertThat(orderState(order)).isEqualTo("COMPLETED");
    assertThat(lineOf(order).body().get("number").asString()).isEqualTo(endingOn(12));
    assertThat(numberIs(endingOn(99))).isEqualTo("AVAILABLE");
    assertThat(numberIs(endingOn(12))).isEqualTo("ASSIGNED");
    assertThat(network.received())
        .extracting(command -> command.commandId().replaceAll(".*:", ""))
        .containsExactly("1", "2");
    assertThat(network.received())
        .extracting(Command::msisdn)
        .containsExactly(endingOn(99), endingOn(12));
    assertThat(rows("select state || ' ' || repair from fallout_case"))
        .containsExactly("RESOLVED CHANGE_NUMBER");
    assertThat(
            rows(
                "select left(before ->> 'line', 4) || left(after ->> 'line', 4)"
                    + " || (before ->> 'line' <> after ->> 'line')"
                    + " from audit_entry where action = 'fallout.repair'"))
        .containsExactly("*** *** true");
  }

  @Test
  void aStateOrderThatWasRefusedOnceReachesTheNetworkAfterARetry() {
    Answer line = line();
    network.decides(command -> Fate.REFUSED);
    Answer suspended = act(line, "suspend", ASKED);
    settle();
    assertThat(suspended.body().get("applying").asBoolean()).isTrue();
    assertThat(read(line).body().get("applying").asBoolean()).isTrue();
    assertThat(rows("select code from fallout_case")).containsExactly("STATE-MISMATCH");

    network.isLikeTheSandbox();
    repaired(repair("RETRY"));

    assertThat(network.line(line.id()).orElseThrow().barred()).isEqualTo(Barred.ALL);
    assertThat(read(line).body().get("applying").asBoolean()).isFalse();
    assertThat(count("select count(*) from fallout_case where state <> 'RESOLVED'")).isZero();
  }

  @Test
  void aProfileThatIsKnownLaterIsAppliedOnRetry() {
    Answer line = line();
    network.decides(command -> command.kind() == Kind.MODIFY ? Fate.PROFILE_UNKNOWN : Fate.HEARD);
    Answer order = ordered(planChange(line, field35));
    settle();
    assertThat(rows("select code from fallout_case")).containsExactly("NET-422-PROFILE");
    assertThat(network.line(line.id()).orElseThrow().profile()).isEqualTo("MB-50");

    network.isLikeTheSandbox();
    repaired(repair("RETRY"));

    assertThat(orderState(order)).isEqualTo("COMPLETED");
    assertThat(network.line(line.id()).orElseThrow().profile()).isEqualTo("MB-100");
  }

  @Test
  void aTryThatArrivesAfterTheRepairIsTooOld() {
    Answer line = line();
    network.decides(command -> Fate.HELD);
    Answer order = ordered(planChange(line, field35));
    settle();
    assertThat(rows("select code from fallout_case")).containsExactly("TECH-EXHAUSTED");
    network.isLikeTheSandbox();
    repaired(repair("RETRY"));
    assertThat(orderState(order)).isEqualTo("COMPLETED");
    Line after = network.line(line.id()).orElseThrow();

    assertThat(network.release()).extracting(answer -> answer.code()).contains("NET-409-OLDER");

    assertThat(network.line(line.id()).orElseThrow()).isEqualTo(after);
  }

  private String idOf(String number) {
    return rows("select id::text from msisdn where number = '" + number + "'").getFirst();
  }
}
