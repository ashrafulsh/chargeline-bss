package dev.chargeline.commerce.domain;

import dev.chargeline.commerce.domain.OrderTask.State;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

public record TaskWork(
    OrderTask task,
    int attempts,
    int failures,
    String lastError,
    Instant notBefore,
    Instant startedAt,
    Instant finishedAt,
    Talk forward,
    Talk undo,
    List<Try> tries) {

  public record Try(String commandId, String answer, Instant at) {}

  public static final int MOST_FAILURES = 6;

  private static final int[] SECONDS_TO_WAIT = {1, 5, 30, 120, 600};
  private static final int NEWEST_TRIES = 50;
  private static final int LONGEST_ERROR = 200;

  public UUID id() {
    return task.id();
  }

  public UUID item() {
    return task.itemId();
  }

  public TaskKind kind() {
    return task.kind();
  }

  public State state() {
    return task.state();
  }

  public boolean isExhausted() {
    return failures >= MOST_FAILURES;
  }

  public boolean isRefused() {
    return state() == State.FAILED && forward.state() == Talk.State.REFUSED;
  }

  public boolean isBeingUndone() {
    return undo.state() == Talk.State.OPEN || undo.state() == Talk.State.CASE;
  }

  public boolean isDueAgain(Instant now) {
    return notBefore != null
        && !notBefore.isAfter(now)
        && (state() == State.RUNNING || undo.state() == Talk.State.OPEN);
  }

  public Talk talk(boolean compensation) {
    return compensation ? undo : forward;
  }

  public String commandId(boolean compensation) {
    return compensation ? id() + ":undo:" + undo.no() : id() + ":" + forward.no();
  }

  public boolean mayBeUnderWay(boolean compensation) {
    return talk(compensation).mayBeUnderWay(commandId(compensation));
  }

  public TaskWork ready() {
    return with(task.in(State.READY), lastError, null, startedAt, null);
  }

  public TaskWork started(Instant now) {
    return with(task.in(State.RUNNING), null, null, now, null);
  }

  public TaskWork done(String note, Instant now) {
    return with(task.in(State.DONE), note, null, startedAt == null ? now : startedAt, now);
  }

  public TaskWork failed(String error, Instant now) {
    return with(task.in(State.FAILED), error, null, startedAt, now);
  }

  public TaskWork skipped(Instant now) {
    return with(task.in(State.SKIPPED), lastError, null, startedAt, now);
  }

  public TaskWork heldUpBy(String error) {
    return with(task, error, notBefore, startedAt, finishedAt);
  }

  public TaskWork waitingUntil(Instant moment) {
    return with(task, lastError, moment, startedAt, finishedAt);
  }

  public TaskWork takenBack(Instant now) {
    TaskWork back = with(task.in(State.COMPENSATED), lastError, null, startedAt, now);
    return kind().isAskedElsewhere()
        ? back.counting(attempts, 0).talking(true, undo.anew(Talk.State.OPEN))
        : back;
  }

  public TaskWork stumbled(String error, Instant now) {
    Duration pause = Duration.ofSeconds(1L << failures);
    return with(task, error, now.plus(pause), startedAt, finishedAt)
        .counting(attempts + 1, failures + 1);
  }

  public TaskWork unheard(String commandId, String error, Instant now) {
    return with(task, error, notBefore, startedAt, finishedAt)
        .counting(attempts, failures + 1)
        .remembering(new Try(commandId, "SILENT", now));
  }

  public TaskWork unanswered(String error, Instant now) {
    TaskWork next = unheard(item().toString(), error, now);
    return next.isExhausted()
        ? next
        : next.waitingUntil(now.plusSeconds(SECONDS_TO_WAIT[next.failures() - 1]));
  }

  public TaskWork answered(NetworkAnswer answer, Instant now) {
    return remembering(
        new Try(answer.commandId(), answer.code(), answer.at() == null ? now : answer.at()));
  }

  public Instant confirmedAt() {
    return forward.state() == Talk.State.DONE && !tries.isEmpty() ? tries.getLast().at() : null;
  }

  public TaskWork sending(boolean compensation, NetworkCommand command) {
    return counting(attempts + 1, failures)
        .talking(
            compensation,
            talk(compensation).sending(command, compensation ? Talk.State.OPEN : Talk.State.SENT));
  }

  public TaskWork sendingAgain() {
    return counting(attempts + 1, failures);
  }

  public TaskWork withANewNumber(boolean compensation) {
    return talking(compensation, talk(compensation).anew(compensation ? Talk.State.OPEN : null));
  }

  public TaskWork talkIs(boolean compensation, Talk.State state) {
    return talking(compensation, talk(compensation).in(state));
  }

  public TaskWork fresh() {
    return counting(attempts, 0);
  }

  private TaskWork with(OrderTask next, String error, Instant pause, Instant start, Instant end) {
    return new TaskWork(
        next, attempts, failures, cut(error), pause, start, end, forward, undo, tries);
  }

  private TaskWork counting(int sends, int misses) {
    return new TaskWork(
        task, sends, misses, lastError, notBefore, startedAt, finishedAt, forward, undo, tries);
  }

  private TaskWork talking(boolean compensation, Talk next) {
    return new TaskWork(
        task,
        attempts,
        failures,
        lastError,
        notBefore,
        startedAt,
        finishedAt,
        compensation ? forward : next,
        compensation ? next : undo,
        tries);
  }

  private TaskWork remembering(Try next) {
    return new TaskWork(
        task,
        attempts,
        failures,
        lastError,
        notBefore,
        startedAt,
        finishedAt,
        forward,
        undo,
        Stream.concat(tries.stream(), Stream.of(next))
            .skip(Math.max(0, tries.size() + 1 - NEWEST_TRIES))
            .toList());
  }

  private static String cut(String error) {
    return error == null || error.length() <= LONGEST_ERROR
        ? error
        : error.substring(0, LONGEST_ERROR);
  }
}
