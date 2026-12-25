package dev.chargeline.commerce.application;

import dev.chargeline.commerce.domain.BillingAccount;
import dev.chargeline.commerce.domain.Fulfilment;
import dev.chargeline.commerce.domain.OrderAction;
import dev.chargeline.commerce.domain.OrderItem;
import java.time.Instant;
import java.util.List;

public record OrderView(OrderRow order, BillingAccount account, List<CaseRow> cases) {

  public boolean isCancellable(Instant now, boolean byStaff) {
    boolean open =
        switch (order.state()) {
          case ACKNOWLEDGED, HELD, IN_PROGRESS -> true;
          default -> false;
        };
    return open
        && (byStaff || !OrderItem.endsALine(order.wishes()))
        && order.items().stream()
            .noneMatch(
                item ->
                    item.wish().action() == OrderAction.SET_STATE || isPastTheReturn(item, now));
  }

  private boolean isPastTheReturn(OrderRow.Item item, Instant now) {
    return isEndedOnItsDay(item, now)
        || Fulfilment.isPastTheReturn(
            order.tasks().stream()
                .map(OrderRow.Task::task)
                .filter(task -> task.itemId().equals(item.wish().id()))
                .toList());
  }

  static boolean isEndedOnItsDay(OrderRow.Item item, Instant now) {
    return item.wish().action() == OrderAction.DELETE
        && item.wish().start() != OrderItem.Start.NOW
        && item.startsAt() != null
        && !item.startsAt().isAfter(now);
  }
}
