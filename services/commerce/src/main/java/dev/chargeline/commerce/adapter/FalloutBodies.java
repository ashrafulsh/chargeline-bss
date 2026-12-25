package dev.chargeline.commerce.adapter;

import dev.chargeline.commerce.adapter.generated.CustomerSegment;
import dev.chargeline.commerce.adapter.generated.FalloutCase;
import dev.chargeline.commerce.adapter.generated.FalloutCode;
import dev.chargeline.commerce.adapter.generated.FalloutEntry;
import dev.chargeline.commerce.adapter.generated.FalloutState;
import dev.chargeline.commerce.adapter.generated.FalloutTry;
import dev.chargeline.commerce.adapter.generated.Repair;
import dev.chargeline.commerce.application.CaseRow;
import dev.chargeline.commerce.application.FalloutCases.CaseView;

final class FalloutBodies {

  private FalloutBodies() {}

  static FalloutCase one(CaseView view) {
    return new FalloutCase(
            entry(view.row()),
            view.repairs().stream().sorted().map(repair -> Repair.valueOf(repair.name())).toList(),
            view.tries().stream()
                .map(once -> new FalloutTry(once.answer(), once.at()).commandId(once.commandId()))
                .toList())
        .note(view.row().lastError());
  }

  static FalloutEntry entry(CaseRow row) {
    return new FalloutEntry(
            row.id(),
            row.orderId(),
            row.orderNumber(),
            row.taskId(),
            row.task().name(),
            FalloutCode.fromValue(row.code().code()),
            row.compensation(),
            FalloutState.valueOf(row.state().name()),
            row.customer(),
            CustomerSegment.valueOf(row.segment().name()),
            row.attempts(),
            row.dueAt(),
            row.openedAt())
        .assignee(row.assignee())
        .line(row.line())
        .resolvedAt(row.resolvedAt())
        .repair(row.repair() == null ? null : Repair.valueOf(row.repair().name()))
        .reason(row.reason())
        .reference(row.reference());
  }
}
