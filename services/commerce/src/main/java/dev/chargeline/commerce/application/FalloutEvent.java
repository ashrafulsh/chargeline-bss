package dev.chargeline.commerce.application;

import dev.chargeline.commerce.domain.FalloutCode;
import dev.chargeline.commerce.domain.Repair;
import dev.chargeline.commerce.domain.TaskKind;
import dev.chargeline.commerce.domain.TaskWork;
import dev.chargeline.platform.messaging.Message;
import java.time.Instant;
import java.util.UUID;

record FalloutEvent(
    UUID caseId,
    UUID orderId,
    String orderNumber,
    UUID taskId,
    TaskKind task,
    String code,
    Boolean compensation,
    Instant dueAt,
    Repair repair,
    Instant at) {

  static Message opened(
      OrderWork work, TaskWork task, UUID id, FalloutCode code, boolean compensation, Instant due) {
    return message(
        "order.fallout-opened",
        new FalloutEvent(
            id,
            work.order().id(),
            work.order().number(),
            task.id(),
            task.kind(),
            code.code(),
            compensation,
            due,
            null,
            work.now()));
  }

  static Message closed(OrderWork work, UUID id, Repair repair) {
    return message(
        "order.fallout-closed",
        new FalloutEvent(
            id,
            work.order().id(),
            work.order().number(),
            null,
            null,
            null,
            null,
            null,
            repair,
            work.now()));
  }

  private static Message message(String type, FalloutEvent event) {
    return new Message(event.orderId().toString(), type, 1, OfferTable.JSON.valueToTree(event));
  }
}
