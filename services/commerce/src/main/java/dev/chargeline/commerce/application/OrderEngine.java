package dev.chargeline.commerce.application;

import dev.chargeline.commerce.application.FalloutTable.Solution;
import dev.chargeline.commerce.application.Notifications.Wish;
import dev.chargeline.commerce.application.OrderTable.Mode;
import dev.chargeline.commerce.application.Subscriptions.Person;
import dev.chargeline.commerce.domain.FalloutCode;
import dev.chargeline.commerce.domain.LineRefused;
import dev.chargeline.commerce.domain.OrderItem;
import dev.chargeline.commerce.domain.OrderItem.Start;
import dev.chargeline.commerce.domain.OrderTask.State;
import dev.chargeline.commerce.domain.Repair;
import dev.chargeline.commerce.domain.TaskKind;
import dev.chargeline.commerce.domain.TaskWork;
import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.web.TenantDirectory;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class OrderEngine {

  private static final Logger LOG = LoggerFactory.getLogger(OrderEngine.class);
  private static final UUID BEFORE_ALL = new UUID(0, 0);
  private static final String KEEPER = "commerce";
  static final Duration PATIENCE = Duration.ofHours(1);

  private final TenantDirectory operators;
  private final FulfilmentTable table;
  private final TaskFlow flow;
  private final OrderTable orders;
  private final Subscriptions lines;
  private final Stock stock;
  private final Notifications notifications;
  private final TransactionTemplate transaction;
  private final Clock clock;

  OrderEngine(
      TenantDirectory operators,
      FulfilmentTable table,
      TaskFlow flow,
      OrderTable orders,
      Subscriptions lines,
      Stock stock,
      Notifications notifications,
      TransactionTemplate transaction,
      Clock clock) {
    this.operators = operators;
    this.table = table;
    this.flow = flow;
    this.orders = orders;
    this.lines = lines;
    this.stock = stock;
    this.notifications = notifications;
    this.transaction = nested(transaction);
    this.clock = clock;
  }

  static TransactionTemplate nested(TransactionTemplate outer) {
    TransactionTemplate nested = new TransactionTemplate(outer.getTransactionManager());
    nested.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);
    return nested;
  }

  public void work() {
    for (Optional<UUID> operator = operators.after(BEFORE_ALL);
        operator.isPresent();
        operator = operators.after(operator.get())) {
      UUID one = operator.get();
      try {
        TenantContext.call(
            one,
            () -> {
              workForOne();
              return null;
            });
      } catch (RuntimeException failed) {
        LOG.error("The orders of operator {} wait for the next round", one, failed);
      }
    }
  }

  public void workForOne() {
    transaction.execute(status -> table.ordersToAskAgain(clock.instant())).forEach(this::askAgain);
    transaction.execute(status -> table.ordersWithWork(clock.instant())).forEach(this::run);
  }

  private void askAgain(UUID order) {
    try {
      transaction.executeWithoutResult(
          status ->
              flow.openUnlessInWork(order)
                  .ifPresent(
                      work -> {
                        work.tasks().stream()
                            .filter(task -> task.isDueAgain(work.now()))
                            .forEach(task -> askAgain(work, task));
                        flow.save(work);
                      }));
    } catch (RuntimeException failed) {
      LOG.warn("Order {} is asked about again in the next round", order, failed);
    }
  }

  private void askAgain(OrderWork work, TaskWork task) {
    work.put(task.waitingUntil(null));
    flow.enqueue(work, task, task.isBeingUndone());
  }

  void run(UUID order) {
    boolean more = true;
    while (more) {
      UUID[] tried = new UUID[1];
      try {
        more = transaction.execute(status -> oneStep(order, tried));
      } catch (RuntimeException failed) {
        LOG.warn("A task of order {} is tried again", order, failed);
        if (tried[0] == null) {
          return;
        }
        transaction.executeWithoutResult(status -> stumbled(order, tried[0], failed));
        more = false;
      }
    }
  }

  private boolean oneStep(UUID order, UUID[] tried) {
    Optional<OrderWork> found = flow.openUnlessInWork(order).filter(OrderEngine::isRunning);
    Optional<TaskWork> next = found.flatMap(OrderEngine::next);
    if (next.isEmpty()) {
      return false;
    }
    OrderWork work = found.get();
    TaskWork task = next.get();
    tried[0] = task.id();
    flow.isInProgress(work);
    if (task.kind().isAskedElsewhere()) {
      ask(work, task);
    } else {
      perform(work, task);
      flow.finish(work, task.started(work.now()), null);
    }
    flow.save(work);
    return true;
  }

  private static boolean isRunning(OrderWork work) {
    return switch (work.state()) {
      case ACKNOWLEDGED, IN_PROGRESS -> true;
      default -> false;
    };
  }

  private static Optional<TaskWork> next(OrderWork work) {
    return work.tasks().stream()
        .filter(task -> task.state() == State.READY)
        .filter(task -> task.notBefore() == null || !task.notBefore().isAfter(work.now()))
        .findFirst();
  }

  private void ask(OrderWork work, TaskWork task) {
    if (task.kind() == TaskKind.NETWORK_DEACTIVATE) {
      lines.announceTheEnd(work.line(task.item()), startOf(work, task), work.person());
    }
    TaskWork running = task.started(work.now());
    work.put(running);
    flow.enqueue(work, running, false);
  }

  private void perform(OrderWork work, TaskWork task) {
    OrderItem wish = work.item(task.item()).wish();
    UUID line = work.line(task.item());
    switch (task.kind()) {
      case RESERVE_RESOURCES -> stock.assign(work.order().id(), wish.parts());
      case CREATE_SUBSCRIPTION -> {
        UUID made = lines.open(work.account(), wish.offerId(), wish.parts(), work.person());
        table.saveLine(task.item(), made);
        work.madeLine(task.item(), made);
      }
      case CONFIRM_ACTIVE ->
          lines.activate(line, networkTime(work, task, TaskKind.NETWORK_ACTIVATE), work.person());
      case APPLY_CHANGE -> lines.change(line, wish, startOf(work, task), work.person());
      case CONFIRM_TERMINATED -> {
        if (wish.start() == Start.NOW) {
          lines.end(line, networkTime(work, task, TaskKind.NETWORK_DEACTIVATE), work.person());
        } else {
          lines.end(line, startOf(work, task), new Person(KEEPER, null));
        }
      }
      case RELEASE_RESOURCES -> lines.giveBack(line);
      case NOTIFY -> tell(work, task);
      default -> throw new IllegalStateException(task.kind() + " is no work of the engine");
    }
  }

  private void tell(OrderWork work, TaskWork task) {
    boolean isANewLine =
        work.tasksOf(task.item()).stream()
            .anyMatch(other -> other.kind() == TaskKind.CREATE_SUBSCRIPTION);
    if (isANewLine) {
      String offer = work.item(task.item()).offer().name();
      notifications.plan(
          List.of(
              new Wish(
                  task.id(),
                  work.account().id(),
                  "line-active",
                  work.now(),
                  zone -> Map.of("offer", offer))));
    }
  }

  private static Instant startOf(OrderWork work, TaskWork task) {
    OrderRow.Item item = work.item(task.item());
    return item.wish().start() == Start.NOW ? work.now() : item.startsAt();
  }

  private static Instant networkTime(OrderWork work, TaskWork task, TaskKind kind) {
    TaskWork before =
        work.tasksOf(task.item()).stream()
            .filter(other -> other.kind() == kind)
            .findFirst()
            .orElseThrow();
    Instant told = before.confirmedAt();
    if (told == null || told.isAfter(work.now())) {
      return work.now();
    }
    return told.isBefore(before.startedAt()) ? before.startedAt() : told;
  }

  private void stumbled(UUID order, UUID id, RuntimeException failed) {
    flow.open(order)
        .ifPresent(
            work -> {
              TaskWork task = work.task(id);
              if (task.state() == State.READY) {
                TaskWork next = task.stumbled(reasonOf(failed), work.now());
                work.put(next);
                if (next.isExhausted()) {
                  flow.fail(work, next, FalloutCode.TECH_EXHAUSTED, next.lastError());
                }
                flow.save(work);
              }
            });
  }

  private static String reasonOf(RuntimeException failed) {
    return failed instanceof LineRefused
        ? failed.getMessage()
        : "Unexpected: " + failed.getClass().getSimpleName();
  }

  public void startWhatIsDue() {
    Instant now = clock.instant();
    for (List<UUID> due = due(BEFORE_ALL, now); !due.isEmpty(); due = due(due.getLast(), now)) {
      for (UUID order : due) {
        try {
          transaction.executeWithoutResult(status -> startDue(order));
          run(order);
        } catch (RuntimeException failed) {
          LOG.error("Order {} did not start on its day and is tried again", order, failed);
        }
      }
    }
  }

  private List<UUID> due(UUID after, Instant now) {
    return transaction.execute(status -> table.ordersWhoseDayHasCome(after, now));
  }

  private void startDue(UUID order) {
    OrderWork work = flow.open(order).filter(OrderEngine::isRunning).orElse(null);
    if (work == null) {
      return;
    }
    work.tasks().stream()
        .filter(task -> task.state() == State.PENDING && task.notBefore() != null)
        .filter(task -> !task.notBefore().isAfter(work.now()))
        .forEach(task -> start(work, task));
    flow.makeReady(work);
    flow.save(work);
  }

  private void start(OrderWork work, TaskWork task) {
    UUID line = work.line(task.item());
    String hindrance = hindrance(work, task, line);
    if (hindrance == null) {
      table.takeTheLine(work.order().id(), line);
      work.put(task.waitingUntil(null));
      flow.closeCases(
          work, List.of(task.id()), new Solution(Repair.RETRY, "The line is free again.", null));
      return;
    }
    TaskWork waiting = task.heldUpBy(hindrance);
    work.put(waiting);
    if (!task.notBefore().plus(PATIENCE).isAfter(work.now())) {
      flow.openCase(work, waiting, FalloutCode.LINE_BUSY, false);
    }
  }

  private String hindrance(OrderWork work, TaskWork task, UUID line) {
    boolean busy =
        orders.openOrdersOf(List.of(line)).stream()
            .anyMatch(
                other -> other.mode() == Mode.RUNNING && !other.order().equals(work.order().id()));
    if (busy) {
      return "Another order is working on this line.";
    }
    try {
      lines.check(line, work.item(task.item()).wish(), startOf(work, task), work.person());
      return null;
    } catch (LineRefused refused) {
      return refused.getMessage();
    }
  }
}
