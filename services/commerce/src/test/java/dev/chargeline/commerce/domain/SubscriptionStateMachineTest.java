package dev.chargeline.commerce.domain;

import static dev.chargeline.commerce.domain.Lines.CUT;
import static dev.chargeline.commerce.domain.Lines.EXTRA_DATA;
import static dev.chargeline.commerce.domain.Lines.FIELD_20;
import static dev.chargeline.commerce.domain.Lines.FIELD_35;
import static dev.chargeline.commerce.domain.Lines.NOW;
import static dev.chargeline.commerce.domain.Lines.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import dev.chargeline.commerce.domain.LineItem.Role;
import dev.chargeline.commerce.domain.LineRefused.Reason;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

class SubscriptionStateMachineTest {

  private static final String TABLE =
      """
                        ACCEPT         ACTIVATE CANCEL    SUSPEND           RESUME            CHANGE_OFFER TERMINATE         WITHDRAW END
      CREATED           PENDING_ACTIVE -        -         -                 -                 -            -                 -        -
      PENDING_ACTIVE    -              ACTIVE   CANCELLED -                 -                 -            -                 -        -
      ACTIVE            -              -        -         SUSPENDED         -                 ACTIVE       PENDING_TERMINATE -        -
      SUSPENDED         -              -        -         SUSPENDED         ACTIVE            SUSPENDED    PENDING_TERMINATE -        -
      PENDING_TERMINATE -              -        -         PENDING_TERMINATE PENDING_TERMINATE -            -                 SUSPENDED TERMINATED
      TERMINATED        -              -        -         -                 -                 -            -                 -        -
      CANCELLED         -              -        -         -                 -                 -            -                 -        -
      """;

  static Stream<Arguments> cells() {
    List<String[]> rows = TABLE.lines().map(line -> line.strip().split(" +")).toList();
    String[] actions = rows.getFirst();
    return rows.stream()
        .skip(1)
        .flatMap(
            row ->
                Stream.iterate(0, place -> place + 1)
                    .limit(actions.length)
                    .map(
                        place ->
                            Arguments.of(
                                SubscriptionState.valueOf(row[0]),
                                LineAction.valueOf(actions[place]),
                                row[place + 1])));
  }

  @ParameterizedTest
  @EnumSource(names = {"CREATED", "PENDING_ACTIVE", "PENDING_TERMINATE", "TERMINATED", "CANCELLED"})
  void anAddOnNeedsALineInUse(SubscriptionState state) {
    assertThat(refusal(() -> lineIn(state).addOn(id(), EXTRA_DATA, NOW, CUT)))
        .isEqualTo(Reason.NOT_ALLOWED);
  }

  @Test
  void theTableHasEveryCell() {
    assertThat(cells()).hasSize(63);
    assertThat(cells().map(cell -> cell.get()[0] + " " + cell.get()[1]).distinct()).hasSize(63);
  }

  @ParameterizedTest
  @MethodSource("cells")
  void aCommandLeadsToOneStateOrIsRefused(
      SubscriptionState state, LineAction action, String expected) {
    Subscription line = lineIn(state);

    if ("-".equals(expected)) {
      LineRefused refused = catchThrowableOfType(LineRefused.class, () -> apply(line, action, NOW));
      assertThat(refused.reason()).isEqualTo(Reason.NOT_ALLOWED);
      assertThat(refused.state()).isEqualTo(state);
      assertThat(refused.allowed())
          .containsExactlyElementsOf(
              cells()
                  .filter(cell -> cell.get()[0] == state && !"-".equals(cell.get()[2]))
                  .map(cell -> (LineAction) cell.get()[1])
                  .toList());
      return;
    }
    LineStep step = apply(line, action, NOW);
    assertThat(step.after().state()).isEqualTo(SubscriptionState.valueOf(expected));
    assertThat(step.after().version()).isEqualTo(line.version() + 1);
    assertThat(step.before()).isEqualTo(line);
    assertThat(step.action()).isEqualTo(action);
    assertThat(LineAction.allowedIn(state)).contains(action);
  }

  @Test
  void theNetworksInstantOfActivationIsTheStartOfTheOffer() {
    Subscription line = Lines.created(FIELD_20).accept().after().activate(NOW).after();

    assertThat(line.activatedAt()).isEqualTo(NOW);
    assertThat(line.items()).extracting(LineItem::from).containsExactly(NOW);
    assertThat(line.version()).isEqualTo(3);
  }

  @Test
  void aNewPlanStartsAtTheInstantTheOldOneEnds() {
    Subscription line = lineIn(SubscriptionState.ACTIVE).changeTo(id(), FIELD_35, NOW, NOW).after();

    assertThat(line.items())
        .extracting(item -> item.offer().code(), LineItem::from, LineItem::to)
        .containsExactly(
            org.assertj.core.groups.Tuple.tuple("LK-POST-20", START, NOW),
            org.assertj.core.groups.Tuple.tuple("LK-POST-35", NOW, null));
  }

  @Test
  void twoPlansNeverShareAnInstant() {
    Subscription line =
        lineIn(SubscriptionState.ACTIVE)
            .changeTo(id(), FIELD_35, NOW, NOW)
            .after()
            .changeTo(id(), FIELD_20, NOW, NOW)
            .after();

    assertThat(line.items())
        .extracting(LineItem::from)
        .containsExactly(START, NOW, NOW.plusMillis(1));
    assertThat(line.items().get(1).to()).isEqualTo(NOW.plusMillis(1));
  }

  @Test
  void onlyOnePlanWaits() {
    Subscription line = lineIn(SubscriptionState.ACTIVE).changeTo(id(), FIELD_35, NOW, CUT).after();

    assertThat(line.items().getLast().from()).isEqualTo(CUT);
    assertThat(line.offerAt(NOW).orElseThrow().code()).isEqualTo("LK-POST-20");
    assertThat(line.offerAt(CUT).orElseThrow().code()).isEqualTo("LK-POST-35");
    assertThat(line.offerAt(START.minusMillis(1))).isEmpty();
    assertThat(refusal(() -> line.changeTo(id(), FIELD_35, NOW, NOW)))
        .isEqualTo(Reason.CHANGE_WAITS);
    assertThat(line.changeTo(id(), FIELD_20, CUT, CUT).after().items()).hasSize(3);
  }

  @Test
  void anAddOnStandsBesideThePlanAndEndsByItself() {
    Subscription line = lineIn(SubscriptionState.ACTIVE).addOn(id(), EXTRA_DATA, NOW, CUT).after();

    assertThat(line.items().getLast().role()).isEqualTo(Role.ADDON);
    assertThat(line.items().getLast().from()).isEqualTo(NOW);
    assertThat(line.items().getLast().to()).isEqualTo(CUT);
    assertThat(line.items().getFirst().to()).isNull();
    assertThat(line.offerAt(NOW).orElseThrow().code()).isEqualTo("LK-POST-20");
  }

  @Test
  void aLineHasAtMostTwentyAddOnsAtOneTime() {
    Subscription line = lineIn(SubscriptionState.ACTIVE);
    for (int count = 0; count < 20; count++) {
      line = line.addOn(id(), EXTRA_DATA, NOW, CUT).after();
    }
    Subscription full = line;

    assertThat(refusal(() -> full.addOn(id(), EXTRA_DATA, NOW, CUT)))
        .isEqualTo(Reason.TOO_MANY_ADDONS);
    assertThat(full.addOn(id(), EXTRA_DATA, CUT, CUT.plusSeconds(1)).after().items()).hasSize(22);
  }

  @Test
  void theEndClosesWhatRunsAndDropsWhatHasNotBegun() {
    Subscription line =
        lineIn(SubscriptionState.ACTIVE)
            .addOn(id(), EXTRA_DATA, NOW, NOW.plusSeconds(60))
            .after()
            .addOn(id(), EXTRA_DATA, NOW, CUT)
            .after()
            .changeTo(id(), FIELD_35, NOW, CUT)
            .after();
    Instant end = CUT.minusSeconds(1);

    Subscription ended = line.terminate(end).after().end(end).after();

    assertThat(ended.terminatedAt()).isEqualTo(end);
    assertThat(ended.items())
        .extracting(LineItem::to)
        .containsExactly(end, NOW.plusSeconds(60), end);
  }

  @Test
  void aLineThatEndsAtTheInstantItBeganKeepsItsOffer() {
    Subscription line = Lines.created(FIELD_20).accept().after().activate(NOW).after();

    Subscription ended = line.terminate(NOW).after().end(NOW).after();

    assertThat(ended.items()).extracting(LineItem::to).containsExactly(NOW.plusMillis(1));
  }

  @Test
  void aWithdrawnTerminationLeavesNoDate() {
    Subscription ending = lineIn(SubscriptionState.ACTIVE).terminate(CUT).after();
    assertThat(ending.terminateAt()).isEqualTo(CUT);

    Subscription back = ending.withdraw(CUT.minusMillis(1)).after();

    assertThat(back.state()).isEqualTo(SubscriptionState.ACTIVE);
    assertThat(back.terminateAt()).isNull();
  }

  @Test
  void anEndThatHasComeIsNotTakenBack() {
    Subscription ending = lineIn(SubscriptionState.ACTIVE).terminate(CUT).after();

    assertThat(refusal(() -> ending.withdraw(CUT))).isEqualTo(Reason.END_REACHED);
  }

  private static LineStep apply(Subscription line, LineAction action, Instant now) {
    return switch (action) {
      case ACCEPT -> line.accept();
      case ACTIVATE -> line.activate(now);
      case CANCEL -> line.cancel(now);
      case SUSPEND -> line.suspend(SuspensionReason.FRAUD);
      case RESUME -> line.resume(SuspensionReason.CUSTOMER);
      case CHANGE_OFFER -> line.changeTo(id(), FIELD_35, now, now);
      case TERMINATE -> line.terminate(CUT);
      case WITHDRAW -> line.withdraw(now);
      case END -> line.end(now);
    };
  }

  private static Subscription lineIn(SubscriptionState state) {
    return List.of(SubscriptionState.SUSPENDED, SubscriptionState.PENDING_TERMINATE).contains(state)
        ? Lines.in(state, SuspensionReason.CUSTOMER)
        : Lines.in(state);
  }

  private static Reason refusal(Runnable work) {
    return catchThrowableOfType(LineRefused.class, work::run).reason();
  }

  private static UUID id() {
    return UUID.randomUUID();
  }

  @Test
  void nothingFollowsAnEnd() {
    assertThat(Arrays.stream(SubscriptionState.values()).filter(SubscriptionState::isOver))
        .containsExactly(SubscriptionState.TERMINATED, SubscriptionState.CANCELLED)
        .allMatch(state -> LineAction.allowedIn(state).isEmpty());
    assertThat(Arrays.stream(SubscriptionState.values()).filter(SubscriptionState::isLive))
        .containsExactly(
            SubscriptionState.ACTIVE,
            SubscriptionState.SUSPENDED,
            SubscriptionState.PENDING_TERMINATE);
  }
}
