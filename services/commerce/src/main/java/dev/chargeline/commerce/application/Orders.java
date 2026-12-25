package dev.chargeline.commerce.application;

import dev.chargeline.commerce.application.OrderRefused.Reason;
import dev.chargeline.commerce.application.OrderRow.Entry;
import dev.chargeline.commerce.application.OrderRow.HoldReason;
import dev.chargeline.commerce.application.OrderTable.Dated;
import dev.chargeline.commerce.application.OrderTable.Filter;
import dev.chargeline.commerce.application.OrderTable.Mode;
import dev.chargeline.commerce.application.OrderTable.OpenOrder;
import dev.chargeline.commerce.application.Subscriptions.Person;
import dev.chargeline.commerce.domain.AccountKind;
import dev.chargeline.commerce.domain.AccountState;
import dev.chargeline.commerce.domain.BillingAccount;
import dev.chargeline.commerce.domain.CartRules;
import dev.chargeline.commerce.domain.CustomerRules;
import dev.chargeline.commerce.domain.Decomposition;
import dev.chargeline.commerce.domain.Fault;
import dev.chargeline.commerce.domain.LineItem;
import dev.chargeline.commerce.domain.OfferVersion;
import dev.chargeline.commerce.domain.OrderAction;
import dev.chargeline.commerce.domain.OrderItem;
import dev.chargeline.commerce.domain.OrderItem.Start;
import dev.chargeline.commerce.domain.OrderScene;
import dev.chargeline.commerce.domain.OrderScene.Planned;
import dev.chargeline.commerce.domain.OrderState;
import dev.chargeline.commerce.domain.PricePreview;
import dev.chargeline.commerce.domain.SubmitRules;
import dev.chargeline.commerce.domain.Subscription;
import dev.chargeline.platform.core.Uuid7;
import dev.chargeline.platform.messaging.Audit;
import dev.chargeline.platform.messaging.Change;
import dev.chargeline.platform.messaging.EventTopic;
import dev.chargeline.platform.messaging.Outbox;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class Orders {

  public static final EventTopic TOPIC = EventTopic.kept("commerce.order.v1", Duration.ofDays(14));

  private static final Duration DRAFT_KEPT = Duration.ofDays(7);
  private static final int OTHER_NUMBERS = 3;

  private final OrderTable table;
  private final SubscriptionTable lines;
  private final Subscriptions subscriptions;
  private final TaskFlow flow;
  private final FalloutTable cases;
  private final AccountTable accountTable;
  private final CustomerTable customers;
  private final OfferTable offers;
  private final PrivateValues values;
  private final Accounts accounts;
  private final Stock stock;
  private final TaxDisplay tax;
  private final TransactionTemplate transaction;
  private final Audit audit;
  private final Outbox outbox;
  private final Clock clock;
  private final MeterRegistry metrics;

  Orders(
      OrderTable table,
      SubscriptionTable lines,
      Subscriptions subscriptions,
      TaskFlow flow,
      FalloutTable cases,
      AccountTable accountTable,
      CustomerTable customers,
      OfferTable offers,
      PrivateValues values,
      Accounts accounts,
      Stock stock,
      TaxDisplay tax,
      TransactionTemplate transaction,
      Audit audit,
      Outbox outbox,
      Clock clock,
      MeterRegistry metrics) {
    this.table = table;
    this.lines = lines;
    this.subscriptions = subscriptions;
    this.flow = flow;
    this.cases = cases;
    this.accountTable = accountTable;
    this.customers = customers;
    this.offers = offers;
    this.values = values;
    this.accounts = accounts;
    this.stock = stock;
    this.tax = tax;
    this.transaction = transaction;
    this.audit = audit;
    this.outbox = outbox;
    this.clock = clock;
    this.metrics = metrics;
  }

  public List<Entry> page(OrderState state, UUID account, Person person, UUID after, int size) {
    return transaction.execute(
        status -> table.page(new Filter(state, account, person.customer()), after, size));
  }

  public OrderView order(UUID id, Person person) {
    return transaction.execute(status -> view(orderOf(id, person)));
  }

  public OrderView create(UUID account, Person person) {
    return transaction.execute(
        status -> {
          BillingAccount buyer =
              accountTable
                  .account(account)
                  .filter(found -> person.mayOpen(found.customerId()))
                  .orElseThrow(() -> new OrderRefused(Reason.ACCOUNT_UNKNOWN));
          requireNotClosed(buyer);
          Instant now = now();
          UUID id = Uuid7.at(now);
          table.insert(id, buyer, person.channel(), person.staff(), now);
          return new OrderView(
              told("order.create", null, table.order(id).orElseThrow()), buyer, List.of());
        });
  }

  public OrderView items(UUID id, long version, List<OrderItem> wanted, Person person) {
    return transaction.execute(
        status -> {
          OrderRow read = orderOf(id, person);
          refuseItems(CartRules.check(wanted));
          refuseAnEnd(wanted, person);
          OrderRow before = draft(id, version);
          Set<UUID> known =
              table.known(
                  read.accountId(),
                  ids(wanted, OrderItem::offerId),
                  ids(wanted, OrderItem::lineId));
          Instant now = now();
          Set<UUID> held = stock.hold(id, before.wishes(), wanted, person, now);
          refuseItems(notThere(wanted, known, held));
          table.replaceItems(id, wanted, now);
          return view(told("order.items", before, table.order(id).orElseThrow()));
        });
  }

  public OrderView preview(UUID id, Person person) {
    return transaction.execute(
        status -> {
          OrderRow read = orderOf(id, person);
          OrderRow before = draft(id, null);
          BillingAccount account = accountTable.account(read.accountId()).orElseThrow();
          Instant now = now();
          OrderScene scene = scene(account, before.wishes(), person, Set.of(), now);
          table.savePrice(id, price(scene, before.wishes()), now);
          return new OrderView(
              told("order.preview", before, table.order(id).orElseThrow()), account, List.of());
        });
  }

  public OrderView submit(UUID id, long version, UUID replaces, Person person) {
    return metrics
        .timer("cl.order.submit")
        .record(() -> transaction.execute(status -> submitted(id, version, replaces, person)));
  }

  private OrderView submitted(UUID id, long version, UUID replaces, Person person) {
    UUID buyer = orderOf(id, person).accountId();
    BillingAccount account = accountTable.accountToChange(buyer).orElseThrow();
    OrderRow draft = draft(id, version);
    requireNotClosed(account);
    if (draft.price() == null) {
      throw new OrderRefused(Reason.PRICE_NOT_SHOWN);
    }
    List<OrderItem> items = draft.wishes();
    refuseAnEnd(items, person);
    List<OpenOrder> touched = touched(id, items);
    lines.lock(ids(touched, OpenOrder::line));
    if (replaces != null) {
      table.lockTheNumbers();
      replace(replaces, touched, person);
    }
    requireNobodyElse(touched, items);
    Instant now = now();
    OrderScene scene = scene(account, items, person, stock.keep(id, items, now), now);
    SubmitRules.Result checked = SubmitRules.check(scene, items);
    refuse(checked.faults(), scene, items);
    PricePreview price = price(scene, items);
    if (!price.asksTheSameAs(draft.price())) {
      throw OrderRefused.priceChanged(draft.price(), price);
    }
    boolean held = isOverTheLimit(account, price);
    List<Dated> starts =
        items.stream().map(item -> new Dated(item.id(), scene.startOf(item))).toList();
    table.accept(
        id,
        held ? OrderState.HELD : OrderState.ACKNOWLEDGED,
        held ? HoldReason.CREDIT : null,
        price,
        touched,
        starts,
        now);
    Set<UUID> later =
        items.stream()
            .filter(item -> item.start() != OrderItem.Start.NOW)
            .map(OrderItem::id)
            .collect(Collectors.toSet());
    table.insertTasks(
        id,
        Decomposition.of(checked.parts(), () -> Uuid7.at(now)),
        starts.stream().filter(start -> later.contains(start.id())).toList(),
        now);
    if (!held) {
      announceTheEnds(id, person);
    }
    BillingAccount after =
        items.stream().anyMatch(OrderItem::addsALine)
            ? accounts.settle(account, AccountState.OPEN, now)
            : account;
    OrderRow sent = told("order.submit", draft, table.order(id).orElseThrow());
    announce(sent);
    return new OrderView(sent, after, List.of());
  }

  public OrderView release(UUID id, long version, String reason, Person person) {
    return transaction.execute(
        status -> {
          accountTable.accountToChange(orderOf(id, person).accountId()).orElseThrow();
          OrderRow before = locked(id, version);
          if (before.state() != OrderState.HELD) {
            throw new OrderRefused(Reason.NOT_HELD);
          }
          table.release(id, now());
          announceTheEnds(id, person);
          OrderRow after = table.order(id).orElseThrow();
          audit.record(change("order.release", before, after).because(reason));
          announce(after);
          return view(after);
        });
  }

  private void announceTheEnds(UUID id, Person person) {
    table.order(id).orElseThrow().items().stream()
        .filter(item -> item.wish().action() == OrderAction.DELETE)
        .filter(item -> item.wish().start() != OrderItem.Start.NOW)
        .forEach(
            item -> subscriptions.announceTheEnd(item.wish().lineId(), item.startsAt(), person));
  }

  private void replace(UUID order, List<OpenOrder> touched, Person person) {
    boolean waitsHere =
        table.openOrdersOf(ids(touched, OpenOrder::line)).stream()
            .anyMatch(open -> open.order().equals(order) && open.mode() == Mode.WAITING);
    if (!waitsHere) {
      throw new OrderRefused(Reason.REPLACES_ANOTHER);
    }
    cancelled(order, "Replaced by another order.", person);
  }

  public OrderView cancel(UUID id, String reason, Person person) {
    return transaction.execute(
        status -> {
          orderOf(id, person);
          cancelled(id, reason, person);
          return view(table.order(id).orElseThrow());
        });
  }

  private void cancelled(UUID id, String reason, Person person) {
    OrderWork work = flow.open(id).orElseThrow(() -> new OrderRefused(Reason.UNKNOWN));
    OrderRow before = work.order();
    if (work.state() == OrderState.PENDING_CANCELLATION) {
      return;
    }
    if (work.isAStateOrder()) {
      throw new OrderRefused(Reason.STATE_ORDER);
    }
    refuseAnEnd(before.wishes(), person);
    if (work.isTooLateToTakeBack()) {
      throw new OrderRefused(Reason.PAST_THE_RETURN);
    }
    if (!work.isOpen()) {
      throw new OrderRefused(Reason.NOT_OPEN);
    }
    work.isTakenBackBy(person);
    flow.becomes(work, OrderState.PENDING_CANCELLATION);
    flow.undo(work, Set.copyOf(work.openItems()), TaskFlow.rolledBack(reason));
    flow.save(work);
    audit.record(change("order.cancel", before, table.order(id).orElseThrow()).because(reason));
  }

  void deleteOldDrafts() {
    transaction.executeWithoutResult(
        status -> table.deleteDraftsBefore(clock.instant().minus(DRAFT_KEPT)));
  }

  private void announce(OrderRow order) {
    outbox.publish(TOPIC, List.of(OrderEvent.of(order)));
    metrics.counter("cl.orders", "state", order.state().name()).increment();
  }

  private OrderRow orderOf(UUID id, Person person) {
    return table
        .order(id)
        .filter(order -> person.mayOpen(order.customerId()))
        .orElseThrow(() -> new OrderRefused(Reason.UNKNOWN));
  }

  private OrderRow locked(UUID id, Long version) {
    OrderRow order = table.orderToChange(id).orElseThrow(() -> new OrderRefused(Reason.UNKNOWN));
    if (version != null && order.version() != version) {
      throw new OrderRefused(Reason.CHANGED);
    }
    return order;
  }

  private OrderRow draft(UUID id, Long version) {
    OrderRow order = locked(id, version);
    if (order.state() != OrderState.DRAFT) {
      throw new OrderRefused(Reason.NOT_A_DRAFT);
    }
    return order;
  }

  private static void refuseAnEnd(List<OrderItem> items, Person person) {
    if (person.customer() != null && OrderItem.endsALine(items)) {
      throw new OrderRefused(Reason.STAFF_ONLY);
    }
  }

  private static void requireNotClosed(BillingAccount account) {
    if (account.state() == AccountState.CLOSED) {
      throw new OrderRefused(Reason.ACCOUNT_CLOSED);
    }
  }

  private static List<OpenOrder> touched(UUID order, List<OrderItem> items) {
    Map<UUID, List<OrderItem>> byLine =
        items.stream()
            .filter(item -> item.lineId() != null && item.action() != OrderAction.NO_CHANGE)
            .collect(Collectors.groupingBy(OrderItem::lineId));
    return byLine.entrySet().stream()
        .map(
            line ->
                new OpenOrder(
                    line.getKey(),
                    line.getValue().stream().allMatch(item -> item.start() != Start.NOW)
                        ? Mode.WAITING
                        : Mode.RUNNING,
                    order))
        .toList();
  }

  private void requireNobodyElse(List<OpenOrder> touched, List<OrderItem> items) {
    if (touched.isEmpty()) {
      return;
    }
    Set<UUID> changed =
        ids(items.stream().filter(OrderItem::changesTheOffer).toList(), OrderItem::lineId);
    for (OpenOrder other : table.openOrdersOf(ids(touched, OpenOrder::line))) {
      if (other.mode() == Mode.RUNNING) {
        throw OrderRefused.because(Reason.LINE_BUSY, other.order());
      }
      if (changed.contains(other.line())) {
        throw OrderRefused.because(Reason.LINE_WAITING, other.order());
      }
    }
  }

  private OrderScene scene(
      BillingAccount account, List<OrderItem> items, Person person, Set<UUID> held, Instant now) {
    List<Subscription> living =
        lines.notOver(account.id(), now).stream().map(LineRow::line).toList();
    List<Planned> planned = table.planned(account.id());
    Set<UUID> touched = ids(items, OrderItem::lineId);
    Set<UUID> needed =
        Stream.of(
                items.stream().map(OrderItem::offerId),
                planned.stream().map(change -> change.item().offerId()),
                living.stream()
                    .filter(line -> touched.contains(line.id()))
                    .flatMap(line -> line.offerAt(now).stream())
                    .map(LineItem.Offer::versionId))
            .flatMap(found -> found)
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());
    Map<UUID, OfferVersion> versions =
        offers.versions(needed).stream()
            .collect(Collectors.toMap(OfferVersion::id, Function.identity()));
    Set<String> accesses =
        items.stream()
            .map(item -> item.parts().accessRef())
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());
    return new OrderScene(
        account,
        person.channel(),
        isOfAge(account, items, now),
        OrderScene.withPlanned(living, planned, versions, now),
        versions,
        held,
        accesses.isEmpty() ? Set.of() : table.takenAccesses(accesses),
        now);
  }

  private boolean isOfAge(BillingAccount account, List<OrderItem> items, Instant now) {
    if (account.kind() != AccountKind.POSTPAID || items.stream().noneMatch(OrderItem::addsALine)) {
      return true;
    }
    CustomerRow customer = customers.customer(account.customerId()).orElseThrow();
    return CustomerRules.isOfAge(customer.kind(), values.birthDate(customer), account.today(now));
  }

  private PricePreview price(OrderScene scene, List<OrderItem> items) {
    int digits = OfferVersion.digitsOf(scene.account().currency());
    return PricePreview.of(
        scene, items, (net, category) -> tax.withTax(net, category, digits).orElseThrow());
  }

  private boolean isOverTheLimit(BillingAccount account, PricePreview price) {
    BigDecimal estimate = price.now().gross();
    return account.creditLimit() != null
        && estimate.signum() > 0
        && table.openAmount(account.id()).add(estimate).compareTo(account.creditLimit()) > 0;
  }

  private void refuse(List<Fault> found, OrderScene scene, List<OrderItem> items) {
    List<Fault> faults = new ArrayList<>(found);
    long size = scene.lines().size() + items.stream().filter(OrderItem::addsALine).count();
    if (size > SubscriptionTable.MOST_LINES) {
      faults.add(
          new Fault(
              "lines.too-many",
              "/accountId",
              "An account has at most 1,000 lines. Open another account."));
    }
    if (!faults.isEmpty()) {
      boolean needsNumbers =
          faults.stream().anyMatch(fault -> fault.code().equals("number.reservation-expired"));
      throw OrderRefused.notPossible(
          faults, needsNumbers ? stock.numbers("AVAILABLE", null, null, OTHER_NUMBERS) : List.of());
    }
  }

  private static void refuseItems(List<Fault> faults) {
    if (!faults.isEmpty()) {
      throw OrderRefused.items(faults);
    }
  }

  private static List<Fault> notThere(List<OrderItem> items, Set<UUID> known, Set<UUID> held) {
    return IntStream.range(0, items.size())
        .boxed()
        .flatMap(
            place -> {
              OrderItem item = items.get(place);
              String at = "/items/" + place;
              return Stream.of(
                      missing(
                          item.offerId(),
                          known,
                          new Fault(
                              "offer.unknown",
                              at + "/offeringVersionId",
                              "There is no such offer.")),
                      missing(
                          item.lineId(),
                          known,
                          new Fault(
                              "line.unknown",
                              at + "/subscriptionId",
                              "This account has no such line.")),
                      missing(
                          item.parts().numberId(),
                          held,
                          new Fault(
                              "number.not-available",
                              at + "/numberId",
                              "This number is not free any more. Choose another one.")),
                      missing(
                          item.parts().simId(),
                          held,
                          new Fault(
                              "sim.not-available",
                              at + "/simId",
                              "This SIM card is not free any more. Choose another one.")))
                  .flatMap(fault -> fault);
            })
        .toList();
  }

  private static Stream<Fault> missing(UUID wanted, Set<UUID> there, Fault fault) {
    return wanted == null || there.contains(wanted) ? Stream.empty() : Stream.of(fault);
  }

  private static <T> Set<UUID> ids(List<T> from, Function<T, UUID> which) {
    return from.stream().map(which).filter(Objects::nonNull).collect(Collectors.toSet());
  }

  private OrderView view(OrderRow order) {
    return new OrderView(
        order, accountTable.account(order.accountId()).orElseThrow(), cases.ofOrder(order.id()));
  }

  private OrderRow told(String action, OrderRow before, OrderRow after) {
    audit.record(change(action, before, after));
    return after;
  }

  private static Change change(String action, OrderRow before, OrderRow after) {
    return Change.of(action, "order", after.id().toString())
        .from(before == null ? null : facts(before))
        .to(facts(after));
  }

  private static Map<String, Object> facts(OrderRow order) {
    Map<String, Object> facts = new HashMap<>();
    facts.put("accountId", order.accountId().toString());
    facts.put("number", order.number());
    facts.put("state", order.state().name());
    facts.put("items", order.items().stream().map(Orders::item).toList());
    if (order.price() != null) {
      facts.put("now", order.price().now().gross().toPlainString());
      facts.put("monthly", order.price().monthly().gross().toPlainString());
    }
    return facts;
  }

  private static String item(OrderRow.Item item) {
    return Stream.of(
            item.wish().action().name(),
            item.offer() == null ? null : item.offer().code(),
            item.wish().lineId() == null ? null : "line " + item.wish().lineId(),
            item.wish().on() == null ? null : "until " + item.wish().on())
        .filter(Objects::nonNull)
        .collect(Collectors.joining(" "));
  }

  private Instant now() {
    return clock.instant().truncatedTo(ChronoUnit.MILLIS);
  }
}
