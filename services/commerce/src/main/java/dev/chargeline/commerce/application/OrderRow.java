package dev.chargeline.commerce.application;

import dev.chargeline.commerce.domain.LineItem.Offer;
import dev.chargeline.commerce.domain.OrderItem;
import dev.chargeline.commerce.domain.OrderState;
import dev.chargeline.commerce.domain.OrderTask;
import dev.chargeline.commerce.domain.PricePreview;
import dev.chargeline.commerce.domain.SalesChannel;
import dev.chargeline.commerce.domain.SuspensionReason;
import dev.chargeline.commerce.domain.Talk;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record OrderRow(
    UUID id,
    long version,
    String number,
    UUID accountId,
    UUID customerId,
    SalesChannel channel,
    String staff,
    OrderState state,
    HoldReason holdReason,
    PricePreview price,
    Instant createdAt,
    Instant submittedAt,
    Instant completedAt,
    List<Item> items,
    List<Task> tasks) {

  public enum HoldReason {
    CREDIT
  }

  public enum ItemState {
    DRAFT,
    OPEN,
    DONE,
    FAILED,
    CANCELLED
  }

  public record Target(SuspensionReason addReason, SuspensionReason removeReason) {}

  public record Item(
      OrderItem wish,
      ItemState state,
      Offer offer,
      String line,
      String number,
      String iccid,
      Target target,
      Instant startsAt) {}

  public record Task(
      OrderTask task,
      Instant startedAt,
      Instant finishedAt,
      Instant notBefore,
      int attempts,
      String lastError,
      Talk.State undo) {}

  public record Entry(
      UUID id,
      String number,
      OrderState state,
      HoldReason holdReason,
      String account,
      String customer,
      String currency,
      int size,
      BigDecimal monthly,
      Instant createdAt,
      Instant submittedAt) {}

  List<OrderItem> wishes() {
    return items.stream().map(Item::wish).toList();
  }
}
