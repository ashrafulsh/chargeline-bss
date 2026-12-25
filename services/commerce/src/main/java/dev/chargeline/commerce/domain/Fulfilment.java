package dev.chargeline.commerce.domain;

import dev.chargeline.commerce.domain.OrderTask.State;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

public final class Fulfilment {

  public record Ends(int open, int done, int failed) {

    public OrderState state() {
      if (open > 0) {
        return OrderState.IN_PROGRESS;
      }
      if (failed == 0) {
        return OrderState.COMPLETED;
      }
      return done == 0 ? OrderState.FAILED : OrderState.PARTIAL;
    }
  }

  private static final Set<TaskKind> CAN_BE_UNDONE =
      Set.of(
          TaskKind.RESERVE_RESOURCES,
          TaskKind.CREATE_SUBSCRIPTION,
          TaskKind.COLLECT_PREPAID,
          TaskKind.NETWORK_ACTIVATE,
          TaskKind.NETWORK_MODIFY);
  private static final Set<TaskKind> FINAL_WHEN_DONE =
      Set.of(TaskKind.CONFIRM_ACTIVE, TaskKind.APPLY_CHANGE);
  private static final Set<State> BEGUN = Set.of(State.RUNNING, State.FAILED, State.DONE);

  private Fulfilment() {}

  public static List<OrderTask> ready(List<OrderTask> plan) {
    Map<UUID, State> states =
        plan.stream().collect(Collectors.toMap(OrderTask::id, OrderTask::state));
    return plan.stream()
        .filter(task -> task.state() == State.PENDING)
        .filter(task -> task.dependsOn().stream().allMatch(id -> states.get(id) == State.DONE))
        .toList();
  }

  public static Set<UUID> covered(UUID item, List<OrderTask> plan) {
    Map<UUID, OrderTask> tasks =
        plan.stream().collect(Collectors.toMap(OrderTask::id, Function.identity()));
    Set<UUID> covered = new HashSet<>(Set.of(item));
    boolean grows = true;
    while (grows) {
      grows =
          covered.addAll(
              plan.stream()
                  .filter(
                      task ->
                          task.dependsOn().stream()
                              .anyMatch(before -> covered.contains(tasks.get(before).itemId())))
                  .map(OrderTask::itemId)
                  .collect(Collectors.toSet()));
    }
    return Set.copyOf(covered);
  }

  public static List<OrderTask> toUndo(List<OrderTask> covered, Set<UUID> refused) {
    return covered.stream()
        .filter(task -> CAN_BE_UNDONE.contains(task.kind()))
        .filter(task -> BEGUN.contains(task.state()) && !refused.contains(task.id()))
        .toList()
        .reversed();
  }

  public static boolean isPastTheReturn(List<OrderTask> item) {
    return item.stream()
        .anyMatch(
            task ->
                task.kind() == TaskKind.NETWORK_DEACTIVATE
                    ? BEGUN.contains(task.state())
                    : task.state() == State.DONE && FINAL_WHEN_DONE.contains(task.kind()));
  }
}
