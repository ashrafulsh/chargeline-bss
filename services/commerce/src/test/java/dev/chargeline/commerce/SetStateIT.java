package dev.chargeline.commerce;

import static dev.chargeline.commerce.ParentCycleIT.together;
import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.commerce.TestNetwork.Fate;
import dev.chargeline.commerce.application.LineView;
import dev.chargeline.commerce.application.Subscriptions;
import dev.chargeline.commerce.domain.LineRefused;
import dev.chargeline.commerce.domain.SuspensionReason;
import dev.chargeline.sandbox.domain.Command.Barred;
import dev.chargeline.sandbox.domain.Command.Kind;
import dev.chargeline.sandbox.domain.Line;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@Tag("long")
class SetStateIT extends DrivenCase {

  private static final String ASKED = "{\"reason\":\"CUSTOMER\"}";
  private static final long SEED = 20270110L;

  @Autowired private Subscriptions lines;

  @Test
  void aSuspensionReachesTheNetwork() {
    Answer line = line();

    Answer suspended = act(line, "suspend", ASKED);

    assertThat(state(suspended)).isEqualTo("SUSPENDED");
    assertThat(barred(line)).isEqualTo(Barred.NONE);
    settle();
    assertThat(barred(line)).isEqualTo(Barred.ALL);
    assertThat(read(line).body().get("applying").asBoolean()).isFalse();
  }

  @Test
  void oneReasonLessOfTwoSaysNothingToTheNetwork() {
    Answer line = line();
    suspend(line, SuspensionReason.DUNNING);
    suspend(line, SuspensionReason.FRAUD);
    settle();
    int before = network.received().size();

    resume(line, SuspensionReason.DUNNING);
    settle();

    assertThat(network.received()).hasSize(before);
    assertThat(barred(line)).isEqualTo(Barred.ALL);
    assertThat(count("select count(*) from product_order where state <> 'COMPLETED'")).isZero();
  }

  @Test
  void aBlockIsNeverLiftedByAPaymentAtTheSameMoment() throws InterruptedException {
    Answer line = line();
    for (int round = 0; round < 100; round++) {
      suspend(line, SuspensionReason.DUNNING);
      settle();
      together(
          List.of(
              () -> resume(line, SuspensionReason.DUNNING),
              () -> suspend(line, SuspensionReason.FRAUD)));
      settle();
      assertThat(barred(line)).as("round " + round).isEqualTo(Barred.ALL);
      resume(line, SuspensionReason.FRAUD);
      settle();
      assertThat(barred(line)).as("round " + round).isEqualTo(Barred.NONE);
    }
  }

  @Test
  void threeWishesAtOnceEndWhereTheStoredLineIs() throws InterruptedException {
    Answer line = line();
    Random chance = new Random(SEED);
    for (int round = 0; round < 200; round++) {
      suspend(line, SuspensionReason.DUNNING);
      driveAll();
      Fate[] fates = {Fate.HEARD, Fate.HELD, Fate.LOST, Fate.ANSWER_LOST};
      network.decides(command -> fates[chance.nextInt(fates.length)]);
      together(
          List.<Callable<Object>>of(
              () -> resume(line, SuspensionReason.DUNNING),
              () -> suspend(line, SuspensionReason.CUSTOMER),
              () -> resume(line, SuspensionReason.CUSTOMER)));
      work();
      driveAll();
      if (chance.nextBoolean()) {
        network.release();
      }
      driveAll();
      network.isLikeTheSandbox();
      settle();
      network.release();

      Barred there = barred(line);
      assertThat(there)
          .as("seed " + SEED + ", round " + round)
          .isEqualTo(state(read(line)).equals("SUSPENDED") ? Barred.ALL : Barred.NONE);
      assertThat(rows("select net_barred from subscription")).containsExactly(there.name());
      assertThat(count("select count(*) from fallout_case")).isZero();
      assertThat(
              count(
                  "select count(*) from product_order"
                      + " where state not in ('COMPLETED', 'CANCELLED')"))
          .isZero();
      if (there == Barred.ALL) {
        resume(line, SuspensionReason.CUSTOMER);
        settle();
      }
    }
  }

  @Test
  void aLineIsOpenedWhileItsPlanChangeRuns() {
    Answer line = line();
    suspend(line, SuspensionReason.CUSTOMER);
    settle();
    network.decides(command -> command.kind() == Kind.MODIFY ? Fate.LOST : Fate.HEARD);
    Answer order = ordered(planChange(line, field35));
    work();
    driveAll();

    resume(line, SuspensionReason.CUSTOMER);
    work();
    driveAll();
    assertThat(barred(line)).isEqualTo(Barred.NONE);

    network.isLikeTheSandbox();
    settle();
    assertThat(orderState(order)).isEqualTo("COMPLETED");
    assertThat(network.line(line.id()).orElseThrow())
        .extracting(Line::profile, Line::barred)
        .containsExactly("MB-100", Barred.NONE);
  }

  @Test
  void aPlanChangeDoesNotOpenASuspendedLine() {
    Answer line = line();
    suspend(line, SuspensionReason.FRAUD);
    settle();

    assertThat(planChange(read(line), field35, "NOW").status()).isEqualTo(200);

    assertThat(network.line(line.id()).orElseThrow())
        .extracting(Line::profile, Line::barred)
        .containsExactly("MB-100", Barred.ALL);
  }

  @Test
  void aNetworkThatIsSilentTwiceOpensTheLineOnTheThirdSend() {
    Answer order = ordered(newLineOf(field20, endingOn(98)));
    settle();
    Answer line = lineOf(order);
    suspend(line, SuspensionReason.CUSTOMER);
    settle();
    int before = network.received().size();

    resume(line, SuspensionReason.CUSTOMER);
    settle();

    assertThat(network.received()).hasSizeGreaterThanOrEqualTo(before + 3);
    assertThat(barred(line)).isEqualTo(Barred.NONE);
  }

  @Test
  void aCustomerWhoPaidWaitsAnHourAtMost() {
    Answer line = line();
    suspend(line, SuspensionReason.DUNNING);
    settle();
    network.decides(command -> Fate.REFUSED);

    resume(line, SuspensionReason.DUNNING);
    settle();

    assertThat(state(read(line))).isEqualTo("ACTIVE");
    assertThat(read(line).body().get("applying").asBoolean()).isTrue();
    assertThat(rows("select code || ' ' || (due_at - opened_at) from fallout_case"))
        .containsExactly("STATE-MISMATCH 01:00:00");
  }

  private Barred barred(Answer line) {
    return network.line(line.id()).orElseThrow().barred();
  }

  private LineView suspend(Answer line, SuspensionReason reason) {
    return change(line, reason, true);
  }

  private LineView resume(Answer line, SuspensionReason reason) {
    return change(line, reason, false);
  }

  private LineView change(Answer line, SuspensionReason reason, boolean suspends) {
    UUID id = UUID.fromString(line.id());
    while (true) {
      try {
        return asOperator(
            () -> {
              long version = lines.line(id, AGENT).row().line().version();
              return suspends
                  ? lines.suspend(id, version, reason, AGENT)
                  : lines.resume(id, version, reason, AGENT);
            });
      } catch (LineRefused refused) {
        if (refused.reason() != LineRefused.Reason.CHANGED) {
          return null;
        }
      }
    }
  }
}
