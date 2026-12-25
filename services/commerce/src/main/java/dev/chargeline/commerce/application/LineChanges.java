package dev.chargeline.commerce.application;

import dev.chargeline.commerce.application.OrderRefused.Reason;
import dev.chargeline.commerce.application.Subscriptions.Person;
import dev.chargeline.commerce.domain.LineRefused;
import dev.chargeline.commerce.domain.OrderAction;
import dev.chargeline.commerce.domain.OrderItem;
import dev.chargeline.commerce.domain.OrderItem.Start;
import dev.chargeline.platform.core.Uuid7;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class LineChanges {

  private final Subscriptions lines;
  private final Orders orders;
  private final OrderTable table;
  private final TransactionTemplate transaction;
  private final Clock clock;

  LineChanges(
      Subscriptions lines,
      Orders orders,
      OrderTable table,
      TransactionTemplate transaction,
      Clock clock) {
    this.lines = lines;
    this.orders = orders;
    this.table = table;
    this.transaction = transaction;
    this.clock = clock;
  }

  public LineView changePlan(UUID id, long version, UUID offer, Start start, Person person) {
    try {
      return ordered(version, wish(OrderAction.MODIFY, id, offer, start, null), person);
    } catch (OrderRefused refused) {
      if (refused.reason() == Reason.LINE_WAITING) {
        throw new LineRefused(LineRefused.Reason.CHANGE_WAITS);
      }
      throw refused;
    }
  }

  public LineView addOn(UUID id, long version, UUID offer, Person person) {
    return ordered(version, wish(OrderAction.ADD, id, offer, Start.NOW, null), person);
  }

  public LineView terminate(UUID id, long version, LocalDate lastDay, Person person) {
    return ordered(
        version,
        wish(OrderAction.DELETE, id, null, lastDay == null ? Start.NOW : Start.ON_DATE, lastDay),
        person);
  }

  public LineView withdraw(UUID id, long version, Person person) {
    return transaction.execute(
        status -> {
          lines.checkedToWithdraw(id, version, person);
          Optional<LineView.Order> waiting =
              table.openOrdersOf(id).stream().filter(LineView.Order::waiting).findFirst();
          if (waiting.isPresent()) {
            orders.cancel(waiting.get().id(), "The end of the line was withdrawn.", person);
          } else {
            lines.takeBackTheEnd(id, person);
          }
          return lines.line(id, person);
        });
  }

  private LineView ordered(long version, OrderItem wish, Person person) {
    return transaction.execute(
        status -> {
          UUID account = lines.checked(wish.lineId(), version, wish, person);
          table.lockTheNumbers();
          OrderRow draft = orders.create(account, person).order();
          OrderRow filled =
              orders.items(draft.id(), draft.version(), List.of(wish), person).order();
          OrderRow priced = orders.preview(filled.id(), person).order();
          orders.submit(priced.id(), priced.version(), null, person);
          return lines.line(wish.lineId(), person);
        });
  }

  private OrderItem wish(OrderAction action, UUID line, UUID offer, Start start, LocalDate on) {
    return new OrderItem(
        Uuid7.at(clock.instant()), action, offer, line, OrderItem.NO_PARTS, start, on);
  }
}
