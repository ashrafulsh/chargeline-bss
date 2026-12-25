package dev.chargeline.commerce.application;

import dev.chargeline.commerce.application.FulfilmentTable.Heard;
import dev.chargeline.commerce.application.FulfilmentTable.Place;
import dev.chargeline.commerce.application.LineRow.Resources;
import dev.chargeline.commerce.domain.Barred;
import dev.chargeline.commerce.domain.FalloutCode;
import dev.chargeline.commerce.domain.NetworkAnswer;
import dev.chargeline.commerce.domain.NetworkCommand;
import dev.chargeline.commerce.domain.NetworkCommand.Kind;
import dev.chargeline.commerce.domain.OrderState;
import dev.chargeline.commerce.domain.OrderTask.State;
import dev.chargeline.commerce.domain.Talk;
import dev.chargeline.commerce.domain.TaskKind;
import dev.chargeline.commerce.domain.TaskWork;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class NetworkTasks {

  private enum Verdict {
    OVER,
    AGAIN
  }

  private record Next(NetworkCommand command, boolean mayBeUnderWay) {}

  private static final int MOST_ROUNDS = 10;
  private static final String OVERTAKEN = "superseded";

  private final FulfilmentTable table;
  private final TaskFlow flow;
  private final SubscriptionTable lines;
  private final OfferTable offers;
  private final OrderTable orders;
  private final Network network;
  private final OrderEngine engine;
  private final TransactionTemplate transaction;
  private final Clock clock;

  NetworkTasks(
      FulfilmentTable table,
      TaskFlow flow,
      SubscriptionTable lines,
      OfferTable offers,
      OrderTable orders,
      Network network,
      OrderEngine engine,
      TransactionTemplate transaction,
      Clock clock) {
    this.table = table;
    this.flow = flow;
    this.lines = lines;
    this.offers = offers;
    this.orders = orders;
    this.network = network;
    this.engine = engine;
    this.transaction = transaction;
    this.clock = clock;
  }

  public void work(UUID task, boolean compensation) {
    Optional<Place> place = transaction.execute(status -> table.place(task));
    if (place.isEmpty()) {
      return;
    }
    try {
      if (compensation || !inOne(() -> isSettled(place.get(), task))) {
        talk(place.get(), task, compensation);
      }
    } catch (Network.Silent silent) {
      throw silent;
    } catch (RuntimeException failed) {
      String error = "Unexpected: " + failed.getClass().getSimpleName();
      if (!inOne(() -> isGivenUp(place.get(), task, compensation, null, error))) {
        throw failed;
      }
    }
    engine.run(place.get().order());
  }

  private void talk(Place place, UUID task, boolean compensation) {
    for (int round = 0; round < MOST_ROUNDS; round++) {
      Next next = inOne(() -> prepared(place, task, compensation, false));
      if (next == null) {
        return;
      }
      String id = next.command().commandId();
      Verdict verdict;
      try {
        Optional<NetworkAnswer> known =
            next.mayBeUnderWay() ? network.answerTo(id) : Optional.empty();
        if (known.isEmpty() && next.mayBeUnderWay()) {
          next = inOne(() -> prepared(place, task, compensation, true));
          if (next == null) {
            return;
          }
          id = next.command().commandId();
        }
        NetworkCommand sent = next.command();
        NetworkAnswer answer = known.isPresent() ? known.get() : network.send(sent);
        verdict = inOne(() -> judged(place, task, compensation, sent, answer));
      } catch (Network.Silent silent) {
        String unheard = id;
        if (inOne(() -> isGivenUp(place, task, compensation, unheard, silent.getMessage()))) {
          return;
        }
        throw silent;
      }
      if (verdict == Verdict.OVER) {
        return;
      }
    }
    String overtaken = "Other commands of this line went past this one ten times.";
    if (!inOne(() -> isGivenUp(place, task, compensation, null, overtaken))) {
      throw new Network.Silent(overtaken, null);
    }
  }

  private <T> T inOne(Supplier<T> work) {
    return transaction.execute(status -> work.get());
  }

  private Next prepared(Place place, UUID id, boolean compensation, boolean notFound) {
    LineRow line = lines.lineToChange(place.line(), clock.instant()).orElseThrow();
    TaskWork task = table.task(id);
    OrderState state = table.place(id).orElseThrow().state();
    if (!isWanted(task, state, compensation)) {
      return null;
    }
    if (task.mayBeUnderWay(compensation)) {
      if (!notFound) {
        return new Next(task.talk(compensation).command(), true);
      }
      if (!compensation
          && (task.kind() == TaskKind.NETWORK_SET_STATE
              || task.forward().state() == Talk.State.ASKED)) {
        task = task.withANewNumber(false);
      } else {
        table.save(List.of(task.sendingAgain()));
        return new Next(task.talk(compensation).command(), false);
      }
    }
    NetworkCommand command = command(place, line, task, compensation);
    table.save(List.of(task.sending(compensation, command)));
    return new Next(command, false);
  }

  private static boolean isWanted(TaskWork task, OrderState order, boolean compensation) {
    return compensation
        ? task.undo().state() == Talk.State.OPEN
        : task.state() == State.RUNNING && order == OrderState.IN_PROGRESS;
  }

  private NetworkCommand command(Place place, LineRow row, TaskWork task, boolean compensation) {
    Barred barred = row.line().wantedInTheNetwork();
    Kind kind = kindOf(task.kind(), compensation);
    boolean namesTheOffer = kind == Kind.ACTIVATE || kind == Kind.MODIFY;
    Resources resources = row.resources();
    return new NetworkCommand(
        task.commandId(compensation),
        row.line().id(),
        table.nextSeq(row.line().id(), barred),
        kind,
        resources.supi(),
        resources.number(),
        resources.accessRef(),
        namesTheOffer ? profile(place, row, task, compensation) : null,
        barred,
        true);
  }

  private static Kind kindOf(TaskKind task, boolean compensation) {
    return switch (task) {
      case NETWORK_ACTIVATE -> compensation ? Kind.DEACTIVATE : Kind.ACTIVATE;
      case NETWORK_MODIFY -> Kind.MODIFY;
      case NETWORK_SET_STATE -> Kind.SET_STATE;
      case NETWORK_DEACTIVATE -> Kind.DEACTIVATE;
      default -> throw new IllegalArgumentException(task + " is not for the network");
    };
  }

  private String profile(Place place, LineRow row, TaskWork task, boolean compensation) {
    UUID version =
        compensation
            ? row.line().offerAt(clock.instant()).orElseThrow().versionId()
            : orders.order(place.order()).orElseThrow().items().stream()
                .filter(item -> item.wish().id().equals(task.item()))
                .findFirst()
                .orElseThrow()
                .wish()
                .offerId();
    return offers.version(version).orElseThrow().terms().speedProfile();
  }

  private Verdict judged(
      Place place, UUID id, boolean compensation, NetworkCommand sent, NetworkAnswer answer) {
    OrderWork work = flow.open(place.order()).orElseThrow();
    TaskWork task = work.task(id).answered(answer, work.now());
    if (answer.isDone()) {
      table.confirm(sent.lineRef(), sent.lineSeq(), sent.barred());
    }
    Verdict verdict = Verdict.OVER;
    if (!sent.commandId().equals(task.commandId(compensation))
        || !isWanted(task, work.state(), compensation)) {
      work.put(task);
    } else if (compensation) {
      verdict = judgedUndo(work, task, answer);
    } else {
      verdict = judgedForward(work, task, answer);
    }
    flow.save(work);
    return verdict;
  }

  private Verdict judgedForward(OrderWork work, TaskWork task, NetworkAnswer answer) {
    if (answer.isDone()) {
      flow.finish(work, task.talkIs(false, Talk.State.DONE), null);
      return Verdict.OVER;
    }
    if (answer.isOlder()) {
      if (task.kind() == TaskKind.NETWORK_SET_STATE) {
        flow.finish(work, task.talkIs(false, Talk.State.OLDER), OVERTAKEN);
        return Verdict.OVER;
      }
      work.put(task.withANewNumber(false));
      return Verdict.AGAIN;
    }
    flow.fail(
        work,
        task.talkIs(false, Talk.State.REFUSED),
        FalloutCode.ofRefusal(answer.code()),
        answer.code());
    return Verdict.OVER;
  }

  private Verdict judgedUndo(OrderWork work, TaskWork task, NetworkAnswer answer) {
    if (answer.isDone()) {
      work.put(task.talkIs(true, Talk.State.DONE));
      flow.settleUndone(work);
      return Verdict.OVER;
    }
    if (answer.isOlder()) {
      work.put(task.withANewNumber(true));
      return Verdict.AGAIN;
    }
    flow.failToUndo(work, task, FalloutCode.ofRefusal(answer.code()), answer.code());
    return Verdict.OVER;
  }

  private boolean isGivenUp(
      Place place, UUID id, boolean compensation, String command, String error) {
    OrderWork work = flow.open(place.order()).orElseThrow();
    TaskWork task = work.task(id);
    if (!isWanted(task, work.state(), compensation)) {
      return true;
    }
    TaskWork unheard = task.unheard(command, error, work.now());
    work.put(unheard);
    if (unheard.isExhausted()) {
      if (compensation) {
        flow.failToUndo(work, unheard, FalloutCode.TECH_EXHAUSTED, error);
      } else {
        flow.fail(work, unheard, FalloutCode.TECH_EXHAUSTED, error);
      }
    }
    flow.save(work);
    return unheard.isExhausted();
  }

  private boolean isSettled(Place place, UUID id) {
    OrderWork work = flow.open(place.order()).orElseThrow();
    TaskWork task = work.task(id);
    if (task.kind() != TaskKind.NETWORK_SET_STATE || !isWanted(task, work.state(), false)) {
      return false;
    }
    LineRow line = lines.line(place.line(), work.now()).orElseThrow();
    if (!hasNothingToSay(work, task, line)) {
      return false;
    }
    flow.finish(work, task, null);
    flow.save(work);
    return true;
  }

  private boolean hasNothingToSay(OrderWork work, TaskWork task, LineRow line) {
    if (line.line().state().isOver()) {
      return true;
    }
    if (task.mayBeUnderWay(false)) {
      return false;
    }
    Heard heard = table.heard(line.line().id());
    OrderRow.Target target = work.item(task.item()).target();
    boolean asksForAChange =
        target != null && (target.addReason() != null || target.removeReason() != null);
    return asksForAChange
        && heard.netSeq() == heard.sentSeq()
        && heard.netBarred() == line.line().wantedInTheNetwork();
  }
}
