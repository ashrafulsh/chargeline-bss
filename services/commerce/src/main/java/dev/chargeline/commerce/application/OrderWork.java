package dev.chargeline.commerce.application;

import dev.chargeline.commerce.application.OrderRow.ItemState;
import dev.chargeline.commerce.application.Subscriptions.Person;
import dev.chargeline.commerce.domain.BillingAccount;
import dev.chargeline.commerce.domain.Fulfilment;
import dev.chargeline.commerce.domain.OrderAction;
import dev.chargeline.commerce.domain.OrderState;
import dev.chargeline.commerce.domain.OrderTask;
import dev.chargeline.commerce.domain.TaskWork;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class OrderWork {

  private final OrderRow order;
  private final BillingAccount account;
  private final Instant now;
  private final Map<UUID, OrderRow.Item> items = new LinkedHashMap<>();
  private final Map<UUID, ItemState> states = new LinkedHashMap<>();
  private final Map<UUID, UUID> lines = new LinkedHashMap<>();
  private final Map<UUID, TaskWork> tasks = new LinkedHashMap<>();
  private final Map<UUID, TaskWork> changed = new LinkedHashMap<>();
  private OrderState state;
  private Person person;

  OrderWork(OrderRow order, List<TaskWork> tasks, BillingAccount account, Instant now) {
    this.order = order;
    this.account = account;
    this.now = now;
    this.state = order.state();
    this.person =
        new Person(
            order.staff() == null ? "customer" : order.staff(),
            order.staff() == null ? order.customerId() : null);
    order
        .items()
        .forEach(
            item -> {
              items.put(item.wish().id(), item);
              states.put(item.wish().id(), item.state());
              lines.put(item.wish().id(), item.wish().lineId());
            });
    tasks.forEach(task -> this.tasks.put(task.id(), task));
  }

  OrderRow order() {
    return order;
  }

  BillingAccount account() {
    return account;
  }

  Instant now() {
    return now;
  }

  Person person() {
    return person;
  }

  void isTakenBackBy(Person other) {
    person = other;
  }

  boolean isAStateOrder() {
    return items.values().stream().anyMatch(item -> item.wish().action() == OrderAction.SET_STATE);
  }

  boolean isOpen() {
    return switch (state) {
      case ACKNOWLEDGED, HELD, IN_PROGRESS -> true;
      default -> false;
    };
  }

  boolean isTooLateToTakeBack() {
    return items.keySet().stream().anyMatch(this::isPastTheReturn);
  }

  boolean isPastTheReturn(UUID item) {
    return OrderView.isEndedOnItsDay(items.get(item), now)
        || Fulfilment.isPastTheReturn(tasksOf(item).stream().map(TaskWork::task).toList());
  }

  OrderState state() {
    return state;
  }

  void is(OrderState next) {
    state = next;
  }

  OrderRow.Item item(UUID id) {
    return items.get(id);
  }

  Collection<OrderRow.Item> items() {
    return items.values();
  }

  UUID line(UUID item) {
    return lines.get(item);
  }

  void madeLine(UUID item, UUID line) {
    lines.put(item, line);
  }

  ItemState stateOf(UUID item) {
    return states.get(item);
  }

  void ended(UUID item, ItemState end) {
    states.put(item, end);
  }

  long count(ItemState wanted) {
    return states.values().stream().filter(wanted::equals).count();
  }

  List<UUID> openItems() {
    return states.keySet().stream().filter(item -> states.get(item) == ItemState.OPEN).toList();
  }

  TaskWork task(UUID id) {
    return tasks.get(id);
  }

  List<TaskWork> tasks() {
    return List.copyOf(tasks.values());
  }

  List<TaskWork> tasksOf(UUID item) {
    return tasks.values().stream().filter(task -> task.item().equals(item)).toList();
  }

  List<OrderTask> plan() {
    return tasks.values().stream().map(TaskWork::task).toList();
  }

  void put(TaskWork task) {
    if (!task.equals(tasks.put(task.id(), task))) {
      changed.put(task.id(), task);
    }
  }

  Collection<TaskWork> takeChanges() {
    List<TaskWork> taken = List.copyOf(changed.values());
    changed.clear();
    return taken;
  }
}
