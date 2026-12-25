package dev.chargeline.commerce.application;

import dev.chargeline.commerce.application.OrderRow.HoldReason;
import dev.chargeline.commerce.domain.OrderAction;
import dev.chargeline.commerce.domain.OrderItem;
import dev.chargeline.commerce.domain.OrderState;
import dev.chargeline.commerce.domain.SalesChannel;
import dev.chargeline.platform.messaging.Message;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

record OrderEvent(
    UUID orderId,
    String orderNumber,
    long version,
    UUID customerId,
    UUID accountId,
    SalesChannel channel,
    OrderState state,
    HoldReason holdReason,
    List<Item> items,
    Instant createdAt,
    Instant submittedAt,
    Instant completedAt) {

  record Item(UUID itemId, OrderAction action, UUID offeringVersionId, UUID subscriptionId) {

    static Item of(OrderItem item) {
      return new Item(item.id(), item.action(), item.offerId(), item.lineId());
    }
  }

  static Message of(OrderRow order) {
    return new Message(
        order.id().toString(),
        "order.state-changed",
        1,
        OfferTable.JSON.valueToTree(
            new OrderEvent(
                order.id(),
                order.number(),
                order.version(),
                order.customerId(),
                order.accountId(),
                order.channel(),
                order.state(),
                order.holdReason(),
                order.wishes().stream().map(Item::of).toList(),
                order.createdAt(),
                order.submittedAt(),
                order.completedAt())));
  }
}
