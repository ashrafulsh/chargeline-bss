package dev.chargeline.commerce.adapter;

import static dev.chargeline.commerce.adapter.CustomerBodies.same;

import dev.chargeline.commerce.adapter.generated.AccountKind;
import dev.chargeline.commerce.adapter.generated.AccountState;
import dev.chargeline.commerce.adapter.generated.CustomerSegment;
import dev.chargeline.commerce.adapter.generated.ImportResult;
import dev.chargeline.commerce.adapter.generated.LineAccount;
import dev.chargeline.commerce.adapter.generated.LineAction;
import dev.chargeline.commerce.adapter.generated.LineCustomer;
import dev.chargeline.commerce.adapter.generated.LineLeft;
import dev.chargeline.commerce.adapter.generated.LineOrder;
import dev.chargeline.commerce.adapter.generated.NumberReservation;
import dev.chargeline.commerce.adapter.generated.NumberState;
import dev.chargeline.commerce.adapter.generated.OfferingKind;
import dev.chargeline.commerce.adapter.generated.PhoneNumber;
import dev.chargeline.commerce.adapter.generated.Restriction;
import dev.chargeline.commerce.adapter.generated.SimCard;
import dev.chargeline.commerce.adapter.generated.SimState;
import dev.chargeline.commerce.adapter.generated.Subscription;
import dev.chargeline.commerce.adapter.generated.SubscriptionEntry;
import dev.chargeline.commerce.adapter.generated.SubscriptionItem;
import dev.chargeline.commerce.adapter.generated.SubscriptionState;
import dev.chargeline.commerce.adapter.generated.SubscriptionStep;
import dev.chargeline.commerce.adapter.generated.SuspensionReason;
import dev.chargeline.commerce.application.LineRow;
import dev.chargeline.commerce.application.LineView;
import dev.chargeline.commerce.application.Stock;
import dev.chargeline.commerce.domain.BillingAccount;
import dev.chargeline.commerce.domain.LineItem;
import dev.chargeline.commerce.domain.LineRefused;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;

final class LineBodies {

  private LineBodies() {}

  static SubscriptionEntry entry(LineRow row, Instant now) {
    var line = row.line();
    return new SubscriptionEntry(
            line.id(), state(line.state()), reasons(line.reasons()), row.isApplying())
        .number(row.resources().number())
        .accessRef(row.resources().accessRef())
        .offer(
            line.offerAt(now)
                .map(LineItem.Offer::name)
                .orElseGet(
                    () -> line.items().isEmpty() ? null : line.items().getLast().offer().name()))
        .terminateAt(line.terminateAt());
  }

  static Subscription line(LineView view, boolean withActors, Instant now) {
    var line = view.line();
    var resources = view.row().resources();
    return new Subscription(
            line.id(),
            String.valueOf(line.version()),
            state(line.state()),
            reasons(line.reasons()),
            same(Restriction.class, line.restriction()),
            view.row().isApplying(),
            account(view.account(), now),
            new LineCustomer(view.account().customerId(), view.account().customerName()),
            line.items().stream().map(LineBodies::item).toList(),
            view.openOrders().stream()
                .map(order -> new LineOrder(order.id(), order.number(), order.waiting()))
                .toList(),
            view.history().stream().map(step -> step(step, withActors)).toList(),
            actions(dev.chargeline.commerce.domain.LineAction.allowedIn(line.state())))
        .number(resources.number())
        .iccid(resources.iccid())
        .accessRef(resources.accessRef())
        .activatedAt(line.activatedAt())
        .terminateAt(line.terminateAt())
        .terminatedAt(line.terminatedAt());
  }

  static PhoneNumber number(Stock.Kept number) {
    return new PhoneNumber(number.id(), number.name(), NumberState.valueOf(number.state()))
        .until(number.until())
        .subscriptionId(number.line());
  }

  static SimCard card(Stock.Kept card) {
    return new SimCard(card.id(), card.name(), SimState.valueOf(card.state()))
        .subscriptionId(card.line());
  }

  static NumberReservation held(Stock.Held held) {
    return new NumberReservation(
        held.until(), held.numbers().stream().map(LineBodies::number).toList());
  }

  static ImportResult imported(Stock.Imported imported) {
    return new ImportResult(imported.added(), imported.known());
  }

  static List<LineLeft> left(List<LineRefused.Line> lines) {
    return lines.stream().map(line -> new LineLeft(line.id(), line.name())).toList();
  }

  static List<LineAction> actions(List<dev.chargeline.commerce.domain.LineAction> allowed) {
    return Arrays.stream(LineAction.values())
        .filter(
            action ->
                allowed.contains(dev.chargeline.commerce.domain.LineAction.valueOf(action.name())))
        .toList();
  }

  static SubscriptionState state(dev.chargeline.commerce.domain.SubscriptionState state) {
    return same(SubscriptionState.class, state);
  }

  static LineAccount account(BillingAccount account, Instant now) {
    return new LineAccount(
        account.id(),
        account.number(),
        same(AccountKind.class, account.kind()),
        same(CustomerSegment.class, account.segment()),
        account.zone(),
        same(AccountState.class, account.state()),
        account.cycle(now).periodEnd(account.today(now)));
  }

  private static List<SuspensionReason> reasons(
      Collection<dev.chargeline.commerce.domain.SuspensionReason> reasons) {
    return reasons.stream().sorted().map(reason -> same(SuspensionReason.class, reason)).toList();
  }

  private static SubscriptionItem item(LineItem item) {
    return new SubscriptionItem(
            item.id(),
            same(SubscriptionItem.RoleEnum.class, item.role()),
            item.offer().versionId(),
            item.offer().code(),
            same(OfferingKind.class, item.offer().kind()),
            item.offer().name(),
            item.from())
        .to(item.to());
  }

  private static SubscriptionStep step(LineView.Step step, boolean withActors) {
    return new SubscriptionStep(
            step.version(),
            state(step.to()),
            SubscriptionStep.ActionEnum.valueOf(step.action()),
            step.at())
        .from(state(step.from()))
        .reason(same(SuspensionReason.class, step.reason()))
        .actor(withActors ? step.actor() : null);
  }
}
