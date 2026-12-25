package dev.chargeline.commerce.application;

import dev.chargeline.commerce.application.Charging.Purchase;
import dev.chargeline.commerce.application.FulfilmentTable.Place;
import dev.chargeline.commerce.domain.FalloutCode;
import dev.chargeline.commerce.domain.Fulfilment;
import dev.chargeline.commerce.domain.OrderState;
import dev.chargeline.commerce.domain.OrderTask.State;
import dev.chargeline.commerce.domain.Talk;
import dev.chargeline.commerce.domain.TaskWork;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiConsumer;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class PrepaidTasks {

  private final FulfilmentTable table;
  private final TaskFlow flow;
  private final Charging charging;
  private final OrderEngine engine;
  private final TransactionTemplate transaction;

  PrepaidTasks(
      FulfilmentTable table,
      TaskFlow flow,
      Charging charging,
      OrderEngine engine,
      TransactionTemplate transaction) {
    this.table = table;
    this.flow = flow;
    this.charging = charging;
    this.engine = engine;
    this.transaction = transaction;
  }

  public void work(UUID task, boolean compensation) {
    Optional<Place> place = transaction.execute(status -> table.place(task));
    if (place.isEmpty()) {
      return;
    }
    UUID order = place.get().order();
    Purchase purchase = transaction.execute(status -> asked(order, task, compensation));
    if (purchase == null) {
      return;
    }
    BiConsumer<OrderWork, TaskWork> outcome = outcomeOf(purchase, compensation);
    transaction.executeWithoutResult(
        status -> {
          OrderWork work = flow.open(order).orElseThrow();
          TaskWork now = work.task(task);
          if (isWanted(now, work.state(), compensation)) {
            outcome.accept(work, now);
            flow.save(work);
          }
        });
    engine.run(order);
  }

  private Purchase asked(UUID order, UUID id, boolean compensation) {
    OrderWork work = flow.open(order).orElseThrow();
    TaskWork task = work.task(id);
    if (!isWanted(task, work.state(), compensation)) {
      return null;
    }
    work.put(task.sendingAgain());
    flow.save(work);
    return new Purchase(
        task.item(),
        work.account().id(),
        work.line(task.item()),
        work.item(task.item()).wish().offerId());
  }

  private static boolean isWanted(TaskWork task, OrderState order, boolean compensation) {
    return task.notBefore() == null
        && (compensation
            ? task.undo().state() == Talk.State.OPEN
            : task.state() == State.RUNNING && order == OrderState.IN_PROGRESS);
  }

  private BiConsumer<OrderWork, TaskWork> outcomeOf(Purchase purchase, boolean compensation) {
    try {
      if (compensation) {
        charging.giveBack(purchase);
        return this::isGivenBack;
      }
      Optional<String> refusal = charging.refusalOf(purchase);
      return refusal.isEmpty()
          ? (work, task) -> flow.finish(work, task, null)
          : (work, task) -> isRefused(work, task, refusal.get());
    } catch (Charging.Silent silent) {
      return (work, task) -> isUnanswered(work, task, compensation, silent.getMessage());
    }
  }

  private void isGivenBack(OrderWork work, TaskWork task) {
    work.put(task.talkIs(true, Talk.State.DONE));
    flow.settleUndone(work);
  }

  private void isRefused(OrderWork work, TaskWork task, String refusal) {
    work.put(task.failed(refusal, work.now()));
    flow.undo(work, Fulfilment.covered(task.item(), work.plan()), TaskFlow.rolledBack("Not paid."));
  }

  private void isUnanswered(OrderWork work, TaskWork task, boolean compensation, String error) {
    TaskWork unheard = task.unanswered(error, work.now());
    if (!unheard.isExhausted()) {
      work.put(unheard);
    } else if (compensation) {
      flow.failToUndo(work, unheard, FalloutCode.TECH_EXHAUSTED, error);
    } else {
      flow.fail(work, unheard, FalloutCode.TECH_EXHAUSTED, error);
    }
  }
}
