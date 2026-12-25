package dev.chargeline.commerce.application;

import dev.chargeline.commerce.application.FalloutTable.Solution;
import dev.chargeline.commerce.application.OrderRow.ItemState;
import dev.chargeline.commerce.domain.AccountState;
import dev.chargeline.commerce.domain.BillingAccount;
import dev.chargeline.commerce.domain.FalloutCode;
import dev.chargeline.commerce.domain.Fulfilment;
import dev.chargeline.commerce.domain.Fulfilment.Ends;
import dev.chargeline.commerce.domain.OrderAction;
import dev.chargeline.commerce.domain.OrderItem;
import dev.chargeline.commerce.domain.OrderState;
import dev.chargeline.commerce.domain.OrderTask;
import dev.chargeline.commerce.domain.OrderTask.State;
import dev.chargeline.commerce.domain.Repair;
import dev.chargeline.commerce.domain.Talk;
import dev.chargeline.commerce.domain.TaskKind;
import dev.chargeline.commerce.domain.TaskWork;
import dev.chargeline.platform.core.Uuid7;
import dev.chargeline.platform.messaging.JobQueue;
import dev.chargeline.platform.messaging.Message;
import dev.chargeline.platform.messaging.Outbox;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

@Component
public class TaskFlow {

  public static final JobQueue QUEUE =
      new JobQueue("network.activation", Duration.ofSeconds(1), Duration.ofSeconds(30), 100);

  public static final JobQueue PURCHASES =
      new JobQueue("charging.purchase", Duration.ofSeconds(1), Duration.ofSeconds(30), 100);

  public record Job(UUID taskId, boolean compensation) {}

  private final FulfilmentTable table;
  private final FalloutTable cases;
  private final OrderTable orders;
  private final AccountTable accountTable;
  private final Accounts accounts;
  private final SubscriptionTable lineTable;
  private final Subscriptions lines;
  private final Stock stock;
  private final Outbox outbox;
  private final Clock clock;
  private final MeterRegistry metrics;

  TaskFlow(
      FulfilmentTable table,
      FalloutTable cases,
      OrderTable orders,
      AccountTable accountTable,
      Accounts accounts,
      SubscriptionTable lineTable,
      Subscriptions lines,
      Stock stock,
      Outbox outbox,
      Clock clock,
      MeterRegistry metrics) {
    this.table = table;
    this.cases = cases;
    this.orders = orders;
    this.accountTable = accountTable;
    this.accounts = accounts;
    this.lineTable = lineTable;
    this.lines = lines;
    this.stock = stock;
    this.outbox = outbox;
    this.clock = clock;
    this.metrics = metrics;
  }

  Optional<OrderWork> openUnlessInWork(UUID order) {
    return table
        .accountOf(order)
        .flatMap(accountTable::accountToChange)
        .filter(account -> table.lockUnlessInWork(order))
        .map(account -> work(order, account));
  }

  Optional<OrderWork> open(UUID order) {
    return table
        .accountOf(order)
        .flatMap(accountTable::accountToChange)
        .map(
            account -> {
              orders.orderToChange(order);
              return work(order, account);
            });
  }

  private OrderWork work(UUID id, BillingAccount account) {
    OrderRow order = orders.order(id).orElseThrow();
    lineTable.lock(
        order.wishes().stream()
            .map(OrderItem::lineId)
            .filter(Objects::nonNull)
            .collect(Collectors.toSet()));
    return new OrderWork(
        order, table.tasks(id), account, clock.instant().truncatedTo(ChronoUnit.MILLIS));
  }

  void save(OrderWork work) {
    table.save(work.takeChanges());
  }

  void enqueue(OrderWork work, TaskWork task, boolean compensation) {
    boolean paid = task.kind() == TaskKind.COLLECT_PREPAID;
    outbox.enqueue(
        paid ? PURCHASES : QUEUE,
        List.of(
            new Message(
                work.order().id().toString(),
                paid ? "purchase.wanted" : "network.command-wanted",
                1,
                new Job(task.id(), compensation))));
  }

  void isInProgress(OrderWork work) {
    if (work.state() == OrderState.ACKNOWLEDGED) {
      becomes(work, OrderState.IN_PROGRESS);
    }
  }

  void finish(OrderWork work, TaskWork task, String note) {
    TaskWork done = task.done(note, work.now());
    work.put(done);
    metrics
        .timer("cl.tasks", "kind", task.kind().name())
        .record(Duration.between(done.startedAt(), work.now()).abs());
    makeReady(work);
    if (work.tasksOf(task.item()).stream().allMatch(other -> other.state() == State.DONE)) {
      endItem(work, task.item(), ItemState.DONE);
    }
    endOrder(work);
  }

  void makeReady(OrderWork work) {
    Fulfilment.ready(work.plan()).stream()
        .map(OrderTask::id)
        .map(work::task)
        .filter(task -> task.notBefore() == null)
        .forEach(task -> work.put(task.ready()));
  }

  void fail(OrderWork work, TaskWork task, FalloutCode code, String error) {
    work.put(task.failed(error, work.now()));
    openCase(work, task, code, false);
  }

  void failToUndo(OrderWork work, TaskWork task, FalloutCode code, String error) {
    work.put(task.heldUpBy(error).talkIs(true, Talk.State.CASE));
    openCase(work, task, code, true);
  }

  void openCase(OrderWork work, TaskWork task, FalloutCode code, boolean compensation) {
    OrderRow.Target target = work.item(task.item()).target();
    Instant due =
        work.now()
            .plus(
                FalloutCode.timeFor(
                    work.account().segment(), target != null && target.removeReason() != null));
    UUID id = Uuid7.at(work.now());
    if (cases.open(id, work.order().id(), task.id(), code, compensation, due, work.now())) {
      tell(FalloutEvent.opened(work, task, id, code, compensation, due));
      metrics.counter("cl.fallout.opened", "code", code.code()).increment();
    }
  }

  void closeCases(OrderWork work, Collection<UUID> tasks, Solution solution) {
    cases
        .close(tasks, solution, work.now())
        .forEach(id -> tell(FalloutEvent.closed(work, id, solution.repair())));
  }

  void undo(OrderWork work, Set<UUID> items, Solution solution) {
    List<TaskWork> covered =
        work.tasks().stream().filter(task -> items.contains(task.item())).toList();
    Set<UUID> refused =
        covered.stream().filter(TaskWork::isRefused).map(TaskWork::id).collect(Collectors.toSet());
    List<OrderTask> toUndo =
        Fulfilment.toUndo(covered.stream().map(TaskWork::task).toList(), refused);
    closeCases(
        work,
        covered.stream().filter(task -> !task.isBeingUndone()).map(TaskWork::id).toList(),
        solution);
    covered.stream()
        .filter(task -> task.state() == State.PENDING || task.state() == State.READY)
        .forEach(task -> work.put(task.skipped(work.now())));
    for (OrderTask task : toUndo) {
      TaskWork back = work.task(task.id()).takenBack(work.now());
      work.put(back);
      if (back.isBeingUndone()) {
        enqueue(work, back, true);
      }
    }
    settleUndone(work);
  }

  void settleUndone(OrderWork work) {
    for (UUID item : work.openItems()) {
      List<TaskWork> tasks = work.tasksOf(item);
      boolean takenBack =
          tasks.stream()
              .anyMatch(task -> task.state() == State.SKIPPED || task.state() == State.COMPENSATED);
      if (takenBack && tasks.stream().noneMatch(TaskWork::isBeingUndone)) {
        giveBack(work, item);
        endItem(
            work,
            item,
            work.state() == OrderState.PENDING_CANCELLATION
                ? ItemState.CANCELLED
                : ItemState.FAILED);
      }
    }
    endOrder(work);
  }

  private void giveBack(OrderWork work, UUID item) {
    OrderItem wish = work.item(item).wish();
    UUID line = work.line(item);
    boolean madeALine =
        work.tasksOf(item).stream()
            .anyMatch(
                task ->
                    task.kind() == TaskKind.CREATE_SUBSCRIPTION
                        && task.state() == State.COMPENSATED);
    if (line == null) {
      stock.leaveUnused(wish.parts());
    } else if (madeALine) {
      lines.cancel(line, work.person());
    } else if (wish.action() == OrderAction.DELETE) {
      lines.takeBackTheEnd(line, work.person());
    }
  }

  private void endItem(OrderWork work, UUID item, ItemState end) {
    table.saveItem(item, end);
    work.ended(item, end);
  }

  private void endOrder(OrderWork work) {
    if (work.openItems().stream().anyMatch(item -> !work.tasksOf(item).isEmpty())) {
      return;
    }
    long failed = work.count(ItemState.FAILED);
    OrderState end =
        work.state() == OrderState.PENDING_CANCELLATION
            ? OrderState.CANCELLED
            : new Ends(0, (int) work.count(ItemState.DONE), (int) failed).state();
    work.openItems()
        .forEach(
            untouched ->
                endItem(
                    work,
                    untouched,
                    end == OrderState.CANCELLED ? ItemState.CANCELLED : ItemState.DONE));
    becomes(work, end);
    metrics
        .timer("cl.order.cycle")
        .record(Duration.between(work.order().submittedAt(), work.now()).abs());
    BillingAccount account = accountTable.account(work.account().id()).orElseThrow();
    if (end != OrderState.COMPLETED
        && account.state() == AccountState.OPEN
        && work.items().stream().anyMatch(item -> isALineThatNeverCame(work, item))
        && !accountTable.lines(account.id()).living()) {
      accounts.settle(account, AccountState.FINAL_BILLING, work.now());
    }
  }

  private static boolean isALineThatNeverCame(OrderWork work, OrderRow.Item item) {
    return item.wish().action() == OrderAction.ADD
        && work.stateOf(item.wish().id()) != ItemState.DONE;
  }

  void becomes(OrderWork work, OrderState next) {
    boolean over =
        switch (next) {
          case COMPLETED, PARTIAL, FAILED, CANCELLED -> true;
          default -> false;
        };
    table.saveOrder(work.order().id(), next, over ? work.now() : null, work.now());
    work.is(next);
    outbox.publish(
        Orders.TOPIC, List.of(OrderEvent.of(orders.order(work.order().id()).orElseThrow())));
    metrics.counter("cl.orders", "state", next.name()).increment();
  }

  private void tell(Message event) {
    outbox.publish(Orders.TOPIC, List.of(event));
  }

  static Solution rolledBack(String reason) {
    return new Solution(Repair.ROLL_BACK, reason, null);
  }
}
