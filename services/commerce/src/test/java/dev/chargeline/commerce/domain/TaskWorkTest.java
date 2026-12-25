package dev.chargeline.commerce.domain;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.commerce.domain.OrderTask.State;
import dev.chargeline.commerce.domain.TaskWork.Try;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

class TaskWorkTest {

  private static final Instant NOON = Instant.parse("2027-01-10T12:00:00Z");
  private static final Instant LATER = NOON.plusSeconds(90);
  private static final UUID ID = new UUID(7, 1);
  private static final UUID ITEM = new UUID(7, 2);

  @Test
  void aTaskThatBeginsForgetsTheOldFaultAndKeepsItsStart() {
    TaskWork ended = work(TaskKind.NETWORK_ACTIVATE, 2).started(NOON).failed("no line", LATER);
    assertThat(ended.lastError()).isEqualTo("no line");
    assertThat(ended.state()).isEqualTo(State.FAILED);
    assertThat(ended.finishedAt()).isEqualTo(LATER);

    TaskWork again = ended.waitingUntil(LATER).ready();
    assertThat(again.state()).isEqualTo(State.READY);
    assertThat(again.lastError()).isEqualTo("no line");
    assertThat(again.startedAt()).isEqualTo(NOON);
    assertThat(again.notBefore()).isNull();
    assertThat(again.finishedAt()).isNull();

    TaskWork running = again.started(LATER);
    assertThat(running.state()).isEqualTo(State.RUNNING);
    assertThat(running.lastError()).isNull();
    assertThat(running.startedAt()).isEqualTo(LATER);
    assertThat(running.id()).isEqualTo(ID);
    assertThat(running.item()).isEqualTo(ITEM);
    assertThat(running.kind()).isEqualTo(TaskKind.NETWORK_ACTIVATE);
  }

  @Test
  void aTaskThatEndsWithoutAStartBeganAtItsEnd() {
    TaskWork task = work(TaskKind.NOTIFY, 0);
    assertThat(task.done("told", LATER).startedAt()).isEqualTo(LATER);
    assertThat(task.done("told", LATER).finishedAt()).isEqualTo(LATER);
    assertThat(task.done("told", LATER).lastError()).isEqualTo("told");
    assertThat(task.done("told", LATER).state()).isEqualTo(State.DONE);
    assertThat(task.started(NOON).done(null, LATER).startedAt()).isEqualTo(NOON);
    assertThat(task.skipped(LATER).state()).isEqualTo(State.SKIPPED);
    assertThat(task.skipped(LATER).finishedAt()).isEqualTo(LATER);
  }

  @ParameterizedTest
  @CsvSource({"0,1", "1,2", "2,4", "5,32"})
  void eachMissDoublesThePause(int failures, long seconds) {
    TaskWork next = work(TaskKind.NETWORK_ACTIVATE, failures).stumbled("away", NOON);
    assertThat(next.notBefore()).isEqualTo(NOON.plusSeconds(seconds));
    assertThat(next.failures()).isEqualTo(failures + 1);
    assertThat(next.attempts()).isEqualTo(4);
    assertThat(next.lastError()).isEqualTo("away");
  }

  @ParameterizedTest
  @CsvSource({"0,1", "1,5", "2,30", "3,120", "4,600"})
  void aWalletThatIsSilentIsAskedAgainAfterALongerPause(int failures, long seconds) {
    TaskWork next = work(TaskKind.COLLECT_PREPAID, failures).unanswered("silent", NOON);

    assertThat(next.notBefore()).isEqualTo(NOON.plusSeconds(seconds));
    assertThat(next.failures()).isEqualTo(failures + 1);
    assertThat(next.isExhausted()).isFalse();
    assertThat(next.tries()).containsExactly(new Try(ITEM.toString(), "SILENT", NOON));
    TaskWork running = next.started(NOON).waitingUntil(next.notBefore());
    assertThat(running.isDueAgain(next.notBefore())).isTrue();
    assertThat(running.isDueAgain(next.notBefore().minusMillis(1))).isFalse();
    assertThat(running.failed("no", NOON).waitingUntil(NOON).isDueAgain(NOON)).isFalse();
    assertThat(running.takenBack(NOON).isDueAgain(LATER)).isFalse();
    assertThat(running.takenBack(NOON).waitingUntil(NOON).isDueAgain(NOON)).isTrue();
  }

  @Test
  void theSixthSilenceOfTheWalletHasNoPause() {
    TaskWork last = work(TaskKind.COLLECT_PREPAID, 5).unanswered("silent", NOON);

    assertThat(last.isExhausted()).isTrue();
    assertThat(last.notBefore()).isNull();
  }

  @Test
  void theSixthMissIsTheLast() {
    TaskWork five = work(TaskKind.NETWORK_ACTIVATE, 5);
    TaskWork six = five.unheard("c", "silent", NOON);
    assertThat(five.isExhausted()).isFalse();
    assertThat(six.isExhausted()).isTrue();
    assertThat(six.attempts()).isEqualTo(3);
    assertThat(six.lastError()).isEqualTo("silent");
    assertThat(six.tries()).containsExactly(new Try("c", "SILENT", NOON));
    assertThat(six.fresh().failures()).isZero();
    assertThat(six.fresh().attempts()).isEqualTo(3);
  }

  @Test
  void onlyTheNewestFiftyTriesAreKept() {
    TaskWork task = work(TaskKind.NETWORK_ACTIVATE, 0);
    for (int sent = 1; sent <= 50; sent++) {
      task = task.unheard("c" + sent, "silent", NOON);
    }
    assertThat(task.tries()).hasSize(50).startsWith(new Try("c1", "SILENT", NOON));
    task = task.answered(new NetworkAnswer("c51", "DONE", null), LATER);
    assertThat(task.tries())
        .hasSize(50)
        .startsWith(new Try("c2", "SILENT", NOON))
        .endsWith(new Try("c51", "DONE", LATER));
  }

  @Test
  void theNetworkSaysWhenItWasDone() {
    TaskWork told =
        work(TaskKind.NETWORK_ACTIVATE, 0).answered(new NetworkAnswer("c", "DONE", NOON), LATER);
    assertThat(told.confirmedAt()).isNull();
    assertThat(told.talkIs(false, Talk.State.DONE).confirmedAt()).isEqualTo(NOON);
    assertThat(work(TaskKind.NETWORK_ACTIVATE, 0).talkIs(false, Talk.State.DONE).confirmedAt())
        .isNull();
  }

  @Test
  void aFaultIsCutAtTwoHundredSigns() {
    TaskWork task = work(TaskKind.NOTIFY, 0);
    assertThat(task.heldUpBy("x".repeat(200)).lastError()).hasSize(200);
    assertThat(task.heldUpBy("x".repeat(201)).lastError()).hasSize(200);
  }

  @Test
  void whatWasSentMayBeUnderWayUntilItGetsANewNumber() {
    TaskWork task = work(TaskKind.NETWORK_ACTIVATE, 0);
    assertThat(task.commandId(false)).isEqualTo(ID + ":1");
    assertThat(task.commandId(true)).isEqualTo(ID + ":undo:0");
    assertThat(task.mayBeUnderWay(false)).isFalse();

    TaskWork sent = task.sending(false, command(task.commandId(false)));
    assertThat(sent.attempts()).isEqualTo(4);
    assertThat(sent.sendingAgain().attempts()).isEqualTo(5);
    assertThat(sent.talk(false).state()).isEqualTo(Talk.State.SENT);
    assertThat(sent.mayBeUnderWay(false)).isTrue();
    assertThat(sent.mayBeUnderWay(true)).isFalse();

    TaskWork renewed = sent.withANewNumber(false);
    assertThat(renewed.commandId(false)).isEqualTo(ID + ":2");
    assertThat(renewed.talk(false).state()).isNull();
    assertThat(renewed.mayBeUnderWay(false)).isFalse();
  }

  @Test
  void aStepInTheNetworkIsUndoneThereAndALocalOneAtOnce() {
    TaskWork away = work(TaskKind.NETWORK_ACTIVATE, 3).takenBack(LATER);
    assertThat(away.state()).isEqualTo(State.COMPENSATED);
    assertThat(away.isBeingUndone()).isTrue();
    assertThat(away.failures()).isZero();
    assertThat(away.commandId(true)).isEqualTo(ID + ":undo:1");
    assertThat(away.sending(true, command("u")).talk(true).state()).isEqualTo(Talk.State.OPEN);
    assertThat(away.withANewNumber(true).talk(true).state()).isEqualTo(Talk.State.OPEN);

    TaskWork local = work(TaskKind.CREATE_SUBSCRIPTION, 3).takenBack(LATER);
    assertThat(local.state()).isEqualTo(State.COMPENSATED);
    assertThat(local.isBeingUndone()).isFalse();
    assertThat(local.finishedAt()).isEqualTo(LATER);
  }

  @ParameterizedTest
  @EnumSource(Talk.State.class)
  void anUndoingIsOpenOrACase(Talk.State state) {
    assertThat(work(TaskKind.NETWORK_ACTIVATE, 0).talkIs(true, state).isBeingUndone())
        .isEqualTo(state == Talk.State.OPEN || state == Talk.State.CASE);
  }

  @Test
  void onlyAFailedTaskWithARefusalIsRefused() {
    TaskWork task = work(TaskKind.NETWORK_ACTIVATE, 0);
    TaskWork refused = task.talkIs(false, Talk.State.REFUSED);
    assertThat(refused.isRefused()).isFalse();
    assertThat(task.failed("away", NOON).isRefused()).isFalse();
    assertThat(refused.failed("taken", NOON).isRefused()).isTrue();
  }

  @ParameterizedTest
  @CsvSource({"DONE,true,false", "NET-409-OLDER,false,true", "NET-409-SIM,false,false"})
  void anAnswerIsDoneOrOlderOrNeither(String code, boolean done, boolean older) {
    NetworkAnswer answer = new NetworkAnswer("c", code, NOON);
    assertThat(answer.isDone()).isEqualTo(done);
    assertThat(answer.isOlder()).isEqualTo(older);
  }

  private static TaskWork work(TaskKind kind, int failures) {
    return new TaskWork(
        new OrderTask(ID, ITEM, kind, State.PENDING, List.of()),
        3,
        failures,
        null,
        null,
        null,
        null,
        new Talk(1, null, null),
        new Talk(0, null, null),
        List.of());
  }

  private static NetworkCommand command(String id) {
    return new NetworkCommand(
        id, ITEM, 1, NetworkCommand.Kind.ACTIVATE, null, null, null, null, null, true);
  }
}
