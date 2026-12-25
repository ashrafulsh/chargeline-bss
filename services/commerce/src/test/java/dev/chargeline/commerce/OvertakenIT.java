package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.commerce.TestNetwork.Fate;
import dev.chargeline.sandbox.domain.Command;
import dev.chargeline.sandbox.domain.Command.Barred;
import dev.chargeline.sandbox.domain.Command.Kind;
import dev.chargeline.sandbox.domain.Line;
import org.junit.jupiter.api.Test;

class OvertakenIT extends DrivenCase {

  private static final String ASKED = "{\"reason\":\"CUSTOMER\"}";

  @Test
  void aPlanChangeThatStateOrdersPassIsSentAgain() {
    Answer line = line();
    network.decides(command -> command.kind() == Kind.MODIFY ? Fate.HELD : Fate.HEARD);
    Answer order = ordered(planChange(line, field35));
    work();
    driveAll();
    assertThat(network.held()).isEqualTo(1);

    Job change = jobs().getFirst();

    network.isLikeTheSandbox();
    Answer suspended = act(read(line), "suspend", ASKED);
    driveAllBut(change);
    act(suspended, "resume", ASKED);
    driveAllBut(change);
    assertThat(network.release()).extracting(answer -> answer.code()).containsOnly("NET-409-OLDER");
    settle();

    assertThat(orderState(order)).isEqualTo("COMPLETED");
    assertThat(network.line(line.id()).orElseThrow())
        .extracting(Line::profile, Line::barred)
        .containsExactly("MB-100", Barred.NONE);
    assertThat(count("select count(*) from fallout_case")).isZero();
  }

  private void driveAllBut(Job change) {
    work();
    jobs().stream().filter(job -> !job.equals(change)).forEach(this::drive);
  }

  @Test
  void aCancelledPlanChangeKeepsTheOldProfileWhoeverPassesWhom() {
    Answer line = line();
    network.decides(command -> command.kind() == Kind.MODIFY ? Fate.HELD : Fate.HEARD);
    Answer order = ordered(planChange(line, field35));
    work();
    driveAll();
    assertThat(cancel(order).status()).isEqualTo(202);
    driveAll();
    assertThat(network.held()).isEqualTo(2);
    act(read(line), "suspend", ASKED);
    network.isLikeTheSandbox();
    settle();
    network.release();

    assertThat(orderState(order)).isEqualTo("CANCELLED");
    assertThat(network.line(line.id()).orElseThrow())
        .extracting(Line::profile, Line::barred)
        .containsExactly("MB-50", Barred.ALL);
    assertThat(count("select count(*) from fallout_case")).isZero();
  }

  @Test
  void theEndOfASuspendedLinePassesEverything() {
    Answer line = line();
    network.decides(command -> command.kind() == Kind.SET_STATE ? Fate.HELD : Fate.HEARD);
    act(line, "suspend", ASKED);
    work();
    driveAll();
    assertThat(network.held()).isEqualTo(1);
    Answer order = ordered(change("DELETE", line));
    network.isLikeTheSandbox();

    settle();
    network.release();

    assertThat(orderState(order)).isEqualTo("COMPLETED");
    assertThat(state(read(line))).isEqualTo("TERMINATED");
    assertThat(network.active()).isEmpty();
    assertThat(network.received()).allMatch(Command::emergencyAlwaysAllowed);
    assertThat(count("select count(*) from fallout_case")).isZero();
  }
}
