package dev.chargeline.commerce.domain;

import dev.chargeline.commerce.domain.LineItem.Offer;
import dev.chargeline.commerce.domain.LineItem.Role;
import dev.chargeline.commerce.domain.LineRefused.Reason;
import java.time.Instant;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

public record Subscription(
    UUID id,
    UUID accountId,
    UUID customerId,
    long version,
    SubscriptionState state,
    Set<SuspensionReason> reasons,
    Restriction restriction,
    Instant activatedAt,
    Instant terminateAt,
    Instant terminatedAt,
    List<LineItem> items) {

  private static final int MOST_ADDONS = 20;

  public static Subscription created(
      UUID id, UUID account, UUID customer, UUID item, Offer offer, Instant now) {
    return new Subscription(
        id,
        account,
        customer,
        1,
        SubscriptionState.CREATED,
        Set.of(),
        Restriction.NONE,
        null,
        null,
        null,
        List.of(new LineItem(item, Role.MAIN, offer, now, null)));
  }

  public Optional<Offer> offerAt(Instant moment) {
    return plans().filter(plan -> plan.runsAt(moment)).findFirst().map(LineItem::offer);
  }

  public Barred wantedInTheNetwork() {
    if (!reasons.isEmpty()) {
      return Barred.ALL;
    }
    return restriction == Restriction.OUTGOING_BARRED ? Barred.OUTGOING : Barred.NONE;
  }

  public LineStep accept() {
    require(LineAction.ACCEPT);
    return step(LineAction.ACCEPT, SubscriptionState.PENDING_ACTIVE, items);
  }

  public LineStep activate(Instant at) {
    require(LineAction.ACTIVATE);
    return new LineStep(
        LineAction.ACTIVATE,
        null,
        this,
        next(
            SubscriptionState.ACTIVE,
            reasons,
            at,
            null,
            null,
            items.stream().map(item -> item.startingAt(at)).toList()));
  }

  public LineStep cancel(Instant at) {
    require(LineAction.CANCEL);
    return step(LineAction.CANCEL, SubscriptionState.CANCELLED, closedAt(afterTheStart(at)));
  }

  public LineStep suspend(SuspensionReason reason) {
    require(LineAction.SUSPEND);
    if (reasons.contains(reason)) {
      throw new LineRefused(Reason.REASON_SET);
    }
    Set<SuspensionReason> set = EnumSet.of(reason);
    set.addAll(reasons);
    return withReasons(LineAction.SUSPEND, reason, set);
  }

  public LineStep resume(SuspensionReason reason) {
    require(LineAction.RESUME);
    if (!reasons.contains(reason)) {
      throw new LineRefused(Reason.REASON_NOT_SET);
    }
    Set<SuspensionReason> left = EnumSet.copyOf(reasons);
    left.remove(reason);
    return withReasons(LineAction.RESUME, reason, left);
  }

  public LineStep changeTo(UUID item, Offer offer, Instant now, Instant start) {
    require(LineAction.CHANGE_OFFER);
    if (plans().anyMatch(plan -> plan.from().isAfter(now))) {
      throw new LineRefused(Reason.CHANGE_WAITS);
    }
    Instant change = afterTheStart(start);
    Stream<LineItem> until =
        items.stream().map(old -> old.role() == Role.MAIN ? old.endingAt(change) : old);
    return withItem(until, new LineItem(item, Role.MAIN, offer, change, null));
  }

  public LineStep addOn(UUID item, Offer offer, Instant now, Instant until) {
    require(LineAction.CHANGE_OFFER);
    long running =
        items.stream().filter(old -> old.role() == Role.ADDON && !old.isOverAt(now)).count();
    if (running >= MOST_ADDONS) {
      throw new LineRefused(Reason.TOO_MANY_ADDONS);
    }
    return withItem(items.stream(), new LineItem(item, Role.ADDON, offer, now, until));
  }

  public LineStep terminate(Instant at) {
    require(LineAction.TERMINATE);
    return new LineStep(
        LineAction.TERMINATE,
        null,
        this,
        next(SubscriptionState.PENDING_TERMINATE, reasons, activatedAt, at, null, items));
  }

  public LineStep withdraw(Instant now) {
    require(LineAction.WITHDRAW);
    if (!terminateAt.isAfter(now)) {
      throw new LineRefused(Reason.END_REACHED);
    }
    return new LineStep(
        LineAction.WITHDRAW,
        null,
        this,
        next(suspendedBy(reasons), reasons, activatedAt, null, null, items));
  }

  public LineStep end(Instant at) {
    require(LineAction.END);
    Instant end = afterTheStart(at);
    return new LineStep(
        LineAction.END,
        null,
        this,
        next(SubscriptionState.TERMINATED, reasons, activatedAt, terminateAt, end, closedAt(end)));
  }

  private LineStep withReasons(
      LineAction action, SuspensionReason reason, Set<SuspensionReason> wanted) {
    SubscriptionState after =
        state == SubscriptionState.PENDING_TERMINATE ? state : suspendedBy(wanted);
    return new LineStep(
        action, reason, this, next(after, wanted, activatedAt, terminateAt, terminatedAt, items));
  }

  private LineStep withItem(Stream<LineItem> before, LineItem item) {
    return step(LineAction.CHANGE_OFFER, state, Stream.concat(before, Stream.of(item)).toList());
  }

  private LineStep step(LineAction action, SubscriptionState after, List<LineItem> changed) {
    return new LineStep(
        action, null, this, next(after, reasons, activatedAt, terminateAt, terminatedAt, changed));
  }

  private Subscription next(
      SubscriptionState after,
      Set<SuspensionReason> why,
      Instant activated,
      Instant ends,
      Instant ended,
      List<LineItem> changed) {
    return new Subscription(
        id,
        accountId,
        customerId,
        version + 1,
        after,
        Set.copyOf(why),
        restriction,
        activated,
        ends,
        ended,
        changed);
  }

  private void require(LineAction action) {
    if (!action.isAllowedIn(state)) {
      throw LineRefused.in(state);
    }
  }

  private Stream<LineItem> plans() {
    return items.stream().filter(item -> item.role() == Role.MAIN);
  }

  private Instant afterTheStart(Instant moment) {
    Instant earliest =
        plans()
            .map(LineItem::from)
            .filter(start -> !start.isAfter(moment))
            .max(Comparator.naturalOrder())
            .orElseGet(() -> plans().findFirst().orElseThrow().from())
            .plusMillis(1);
    return moment.isBefore(earliest) ? earliest : moment;
  }

  private List<LineItem> closedAt(Instant end) {
    return items.stream()
        .filter(item -> item.from().isBefore(end))
        .map(item -> item.endingAt(end))
        .toList();
  }

  private static SubscriptionState suspendedBy(Set<SuspensionReason> reasons) {
    return reasons.isEmpty() ? SubscriptionState.ACTIVE : SubscriptionState.SUSPENDED;
  }
}
