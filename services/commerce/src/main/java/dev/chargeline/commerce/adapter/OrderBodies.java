package dev.chargeline.commerce.adapter;

import static dev.chargeline.commerce.adapter.CustomerBodies.same;

import dev.chargeline.commerce.adapter.generated.ChangeStart;
import dev.chargeline.commerce.adapter.generated.LineCustomer;
import dev.chargeline.commerce.adapter.generated.OfferingKind;
import dev.chargeline.commerce.adapter.generated.Order;
import dev.chargeline.commerce.adapter.generated.OrderAction;
import dev.chargeline.commerce.adapter.generated.OrderEntry;
import dev.chargeline.commerce.adapter.generated.OrderItem;
import dev.chargeline.commerce.adapter.generated.OrderItemWish;
import dev.chargeline.commerce.adapter.generated.OrderMoney;
import dev.chargeline.commerce.adapter.generated.OrderOffer;
import dev.chargeline.commerce.adapter.generated.OrderPrice;
import dev.chargeline.commerce.adapter.generated.OrderPriceRow;
import dev.chargeline.commerce.adapter.generated.OrderState;
import dev.chargeline.commerce.adapter.generated.OrderTask;
import dev.chargeline.commerce.adapter.generated.SalesChannel;
import dev.chargeline.commerce.adapter.generated.SuspensionReason;
import dev.chargeline.commerce.application.Charging;
import dev.chargeline.commerce.application.OrderRow;
import dev.chargeline.commerce.application.OrderView;
import dev.chargeline.commerce.domain.LineItem.Offer;
import dev.chargeline.commerce.domain.LineRules.Parts;
import dev.chargeline.commerce.domain.OrderItem.Start;
import dev.chargeline.commerce.domain.OrderTask.State;
import dev.chargeline.commerce.domain.PricePreview;
import dev.chargeline.platform.core.Uuid7;
import java.time.Instant;
import java.util.List;

final class OrderBodies {

  private OrderBodies() {}

  static dev.chargeline.commerce.domain.OrderItem item(OrderItemWish wish, Instant now) {
    return new dev.chargeline.commerce.domain.OrderItem(
        Uuid7.at(now),
        same(dev.chargeline.commerce.domain.OrderAction.class, wish.getAction()),
        wish.getOfferingVersionId(),
        wish.getSubscriptionId(),
        new Parts(wish.getNumberId(), wish.getSimId(), wish.getAccessRef()),
        start(wish),
        wish.getOn());
  }

  static dev.chargeline.commerce.domain.OrderState state(OrderState state) {
    return same(dev.chargeline.commerce.domain.OrderState.class, state);
  }

  static Order order(OrderView view, boolean staff, Instant now) {
    var order = view.order();
    var account = view.account();
    return new Order(
            order.id(),
            String.valueOf(order.version()),
            same(OrderState.class, order.state()),
            same(SalesChannel.class, order.channel()),
            account.currency(),
            LineBodies.account(account, now),
            new LineCustomer(account.customerId(), account.customerName()),
            order.items().stream().map(OrderBodies::item).toList(),
            order.tasks().stream().map(task -> task(task, staff)).toList(),
            order.createdAt())
        .number(order.number())
        .holdReason(same(Order.HoldReasonEnum.class, order.holdReason()))
        .price(price(order.price()))
        .submittedAt(order.submittedAt())
        .completedAt(order.completedAt())
        .cancellable(view.isCancellable(now, staff))
        .cases(staff ? view.cases().stream().map(FalloutBodies::entry).toList() : List.of());
  }

  static OrderEntry entry(OrderRow.Entry entry) {
    return new OrderEntry(
            entry.id(),
            same(OrderState.class, entry.state()),
            entry.account(),
            entry.customer(),
            entry.currency(),
            entry.size(),
            entry.createdAt())
        .number(entry.number())
        .holdReason(same(OrderEntry.HoldReasonEnum.class, entry.holdReason()))
        .monthly(entry.monthly() == null ? null : entry.monthly().toPlainString())
        .submittedAt(entry.submittedAt());
  }

  static OrderPrice price(PricePreview price) {
    return price == null
        ? null
        : new OrderPrice(
            price.rows().stream().map(OrderBodies::row).toList(),
            money(price.now()),
            money(price.monthly()));
  }

  private static Start start(OrderItemWish wish) {
    if (wish.getWhen() == OrderItemWish.WhenEnum.NEXT_CYCLE) {
      return Start.NEXT_CYCLE;
    }
    return wish.getOn() == null ? Start.NOW : Start.ON_DATE;
  }

  private static OrderItem item(OrderRow.Item item) {
    var wish = item.wish();
    var parts = wish.parts();
    var target = item.target();
    return new OrderItem(
            wish.id(),
            same(OrderAction.class, wish.action()),
            same(OrderItem.StateEnum.class, item.state()),
            same(ChangeStart.class, wish.start()))
        .offer(offer(item.offer()))
        .subscriptionId(wish.lineId())
        .line(item.line())
        .numberId(parts.numberId())
        .number(item.number())
        .simId(parts.simId())
        .iccid(item.iccid())
        .accessRef(parts.accessRef())
        .on(wish.on())
        .addReason(target == null ? null : same(SuspensionReason.class, target.addReason()))
        .removeReason(target == null ? null : same(SuspensionReason.class, target.removeReason()));
  }

  private static OrderOffer offer(Offer offer) {
    return offer == null
        ? null
        : new OrderOffer(
            offer.versionId(), offer.code(), same(OfferingKind.class, offer.kind()), offer.name());
  }

  private static OrderTask task(OrderRow.Task row, boolean staff) {
    var task = row.task();
    return new OrderTask(
            task.id(),
            task.itemId(),
            same(OrderTask.KindEnum.class, task.kind()),
            same(OrderTask.StateEnum.class, task.state()),
            task.dependsOn())
        .startedAt(row.startedAt())
        .finishedAt(row.finishedAt())
        .waitsUntil(task.state() == State.PENDING ? row.notBefore() : null)
        .attempts(row.attempts())
        .note(staff || isForEverybody(row.lastError()) ? row.lastError() : null)
        .undo(same(OrderTask.UndoEnum.class, row.undo()));
  }

  private static boolean isForEverybody(String note) {
    return note != null && Charging.REFUSALS.contains(note);
  }

  private static OrderPriceRow row(PricePreview.Row row) {
    return new OrderPriceRow(row.item(), row.from(), money(row.now()), money(row.monthly()))
        .until(row.until());
  }

  private static OrderMoney money(PricePreview.Money money) {
    return new OrderMoney(money.net().toPlainString(), money.gross().toPlainString());
  }
}
