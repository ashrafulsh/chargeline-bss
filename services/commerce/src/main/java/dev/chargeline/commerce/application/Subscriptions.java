package dev.chargeline.commerce.application;

import dev.chargeline.commerce.application.OrderRow.Target;
import dev.chargeline.commerce.application.OrderTable.Stamp;
import dev.chargeline.commerce.domain.AccountState;
import dev.chargeline.commerce.domain.BillingAccount;
import dev.chargeline.commerce.domain.Decomposition;
import dev.chargeline.commerce.domain.Decomposition.Part;
import dev.chargeline.commerce.domain.Fault;
import dev.chargeline.commerce.domain.LineItem;
import dev.chargeline.commerce.domain.LineItem.Offer;
import dev.chargeline.commerce.domain.LineRefused;
import dev.chargeline.commerce.domain.LineRefused.Reason;
import dev.chargeline.commerce.domain.LineRules;
import dev.chargeline.commerce.domain.LineRules.Buyer;
import dev.chargeline.commerce.domain.LineRules.Parts;
import dev.chargeline.commerce.domain.LineStep;
import dev.chargeline.commerce.domain.OfferNeeds;
import dev.chargeline.commerce.domain.OfferVersion;
import dev.chargeline.commerce.domain.OrderAction;
import dev.chargeline.commerce.domain.OrderItem;
import dev.chargeline.commerce.domain.OrderScene;
import dev.chargeline.commerce.domain.OrderScene.Planned;
import dev.chargeline.commerce.domain.OrderTask;
import dev.chargeline.commerce.domain.OrderTask.State;
import dev.chargeline.commerce.domain.SalesChannel;
import dev.chargeline.commerce.domain.Subscription;
import dev.chargeline.commerce.domain.SubscriptionState;
import dev.chargeline.commerce.domain.SuspensionReason;
import dev.chargeline.platform.core.Uuid7;
import dev.chargeline.platform.messaging.Audit;
import dev.chargeline.platform.messaging.Change;
import dev.chargeline.platform.messaging.Outbox;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

@Service
public class Subscriptions {

  public record Person(String id, UUID customer) {

    boolean mayOpen(UUID owner) {
      return customer == null || customer.equals(owner);
    }

    String staff() {
      return customer == null ? id : null;
    }

    SalesChannel channel() {
      return customer == null ? SalesChannel.STAFF : SalesChannel.SELF_CARE;
    }
  }

  private record Opened(LineRow row, BillingAccount account, Person person, Instant now) {

    Subscription line() {
      return row.line();
    }

    Subscription at(long version) {
      if (row.line().version() != version) {
        throw new LineRefused(Reason.CHANGED);
      }
      return row.line();
    }

    Buyer buyer() {
      return new Buyer(account.kind(), account.segment(), person.channel());
    }

    Instant nextCycle() {
      return midnight(account, account.cycle(now).periodEnd(account.today(now)));
    }
  }

  private final SubscriptionTable table;
  private final OrderTable orders;
  private final AccountTable accountTable;
  private final OfferTable offers;
  private final Accounts accounts;
  private final Stock stock;
  private final TransactionTemplate transaction;
  private final Audit audit;
  private final Outbox outbox;
  private final Clock clock;

  Subscriptions(
      SubscriptionTable table,
      OrderTable orders,
      AccountTable accountTable,
      OfferTable offers,
      Accounts accounts,
      Stock stock,
      TransactionTemplate transaction,
      Audit audit,
      Outbox outbox,
      Clock clock) {
    this.table = table;
    this.orders = orders;
    this.accountTable = accountTable;
    this.offers = offers;
    this.accounts = accounts;
    this.stock = stock;
    this.transaction = transaction;
    this.audit = audit;
    this.outbox = outbox;
    this.clock = clock;
  }

  public List<LineRow> page(UUID account, Person person, UUID after, int size) {
    return transaction.execute(
        status -> {
          accountOf(account, person);
          return table.page(account, after, size, now());
        });
  }

  public LineView line(UUID id, Person person) {
    return transaction.execute(
        status -> {
          LineRow row = lineOf(id, person);
          return view(row, accountTable.account(row.line().accountId()).orElseThrow());
        });
  }

  void cancel(UUID id, Person person) {
    Opened line = openWithItsAccount(id, person);
    done(line, "subscription.cancel", List.of(line.line().cancel(line.now())));
  }

  UUID checked(UUID id, long version, OrderItem wish, Person person) {
    Opened line = openWithItsAccount(id, person);
    Subscription running = line.at(version);
    Instant now = line.now();
    OfferVersion wanted =
        wish.offerId() == null ? null : offers.version(wish.offerId()).orElse(null);
    refuse(
        switch (wish.action()) {
          case ADD -> LineRules.onAnAddOn(wanted, line.buyer(), now);
          case MODIFY ->
              LineRules.onAPlanChange(wanted, running.offerAt(now).orElse(null), line.buyer(), now);
          default -> LineRules.onAnEnd(wish.on(), line.account().today(now));
        });
    Instant start =
        switch (wish.start()) {
          case NOW -> now;
          case NEXT_CYCLE -> line.nextCycle();
          case ON_DATE -> midnight(line.account(), wish.on().plusDays(1));
        };
    if (wish.start() == OrderItem.Start.ON_DATE) {
      met(line, running.terminate(start));
    } else {
      met(line, stepOf(line, wish, start));
    }
    return line.account().id();
  }

  void checkedToWithdraw(UUID id, long version, Person person) {
    Opened line = openWithItsAccount(id, person);
    met(line, line.at(version).withdraw(line.now()));
  }

  public LineView suspend(UUID id, long version, SuspensionReason reason, Person person) {
    return changeState(
        id,
        version,
        "subscription.suspend",
        new Target(reason, null),
        line -> line.suspend(reason),
        person);
  }

  public LineView resume(UUID id, long version, SuspensionReason reason, Person person) {
    return changeState(
        id,
        version,
        "subscription.resume",
        new Target(null, reason),
        line -> line.resume(reason),
        person);
  }

  private LineView changeState(
      UUID id,
      long version,
      String action,
      Target target,
      Function<Subscription, LineStep> change,
      Person person) {
    return transaction.execute(
        status -> {
          Opened line = openAlone(id, person);
          LineStep step = change.apply(line.at(version));
          orderTheState(line, target);
          return done(line, action, List.of(step));
        });
  }

  private void orderTheState(Opened line, Target target) {
    Instant now = line.now();
    UUID order = Uuid7.at(now);
    OrderItem item =
        new OrderItem(
            Uuid7.at(now),
            OrderAction.SET_STATE,
            null,
            line.line().id(),
            OrderItem.NO_PARTS,
            OrderItem.Start.NOW,
            null);
    Person person = line.person();
    orders.insertStateOrder(
        order, line.row(), item, target, new Stamp(person.channel(), person.staff(), now));
    orders.insertTasks(
        order,
        Decomposition.of(
                List.of(new Part(item.id(), item.action(), null, false, false, null)),
                () -> Uuid7.at(now))
            .stream()
            .map(Subscriptions::applied)
            .toList(),
        List.of(),
        now);
    outbox.publish(Orders.TOPIC, List.of(OrderEvent.of(orders.order(order).orElseThrow())));
  }

  private static OrderTask applied(OrderTask task) {
    State state =
        switch (task.kind()) {
          case APPLY_STATE -> State.DONE;
          case NETWORK_SET_STATE -> State.READY;
          default -> task.state();
        };
    return new OrderTask(task.id(), task.itemId(), task.kind(), state, task.dependsOn());
  }

  UUID open(BillingAccount account, UUID offer, Parts parts, Person person) {
    Instant now = now();
    Subscription created =
        Subscription.created(
            Uuid7.at(now),
            account.id(),
            account.customerId(),
            Uuid7.at(now),
            Offer.of(offers.version(offer).orElseThrow()),
            now);
    LineRow row = LineRow.of(created, parts);
    if (!table.insert(row, person.staff(), now)) {
      throw new LineRefused(Reason.ACCESS_NOT_AVAILABLE);
    }
    Opened line = new Opened(row, account, person, now);
    done(line, "subscription.create", met(line, created.accept()));
    return created.id();
  }

  void activate(UUID id, Instant at, Person person) {
    Opened line = openWithItsAccount(id, person);
    done(line, "subscription.activate", List.of(line.line().activate(at)));
  }

  void change(UUID id, OrderItem wish, Instant start, Person person) {
    Opened line = openWithItsAccount(id, person);
    if (wish.action() == OrderAction.ADD) {
      done(line, "subscription.add-on", met(line, stepOf(line, wish, start)));
    } else {
      done(line, "subscription.plan-change", met(line, stepOf(line, wish, start)));
    }
  }

  void check(UUID id, OrderItem wish, Instant start, Person person) {
    Opened line = openWithItsAccount(id, person);
    met(line, stepOf(line, wish, start));
  }

  private LineStep stepOf(Opened line, OrderItem wish, Instant start) {
    Subscription running = line.line();
    return switch (wish.action()) {
      case ADD -> running.addOn(wish.id(), offerOf(wish), line.now(), line.nextCycle());
      case MODIFY -> running.changeTo(wish.id(), offerOf(wish), line.now(), start);
      case DELETE ->
          running.state() == SubscriptionState.PENDING_TERMINATE
              ? running.end(start)
              : running.terminate(start).after().end(start);
      case NO_CHANGE, SET_STATE -> throw new IllegalArgumentException("changes no offer");
    };
  }

  private Offer offerOf(OrderItem wish) {
    return Offer.of(offers.version(wish.offerId()).orElseThrow());
  }

  void announceTheEnd(UUID id, Instant end, Person person) {
    Opened line = openWithItsAccount(id, person);
    if (line.line().state() != SubscriptionState.PENDING_TERMINATE) {
      done(line, "subscription.terminate", List.of(line.line().terminate(end)));
    }
  }

  void takeBackTheEnd(UUID id, Person person) {
    Opened line = openWithItsAccount(id, person);
    if (line.line().state() == SubscriptionState.PENDING_TERMINATE) {
      done(line, "subscription.withdraw", met(line, line.line().withdraw(line.now())));
    }
  }

  Instant end(UUID id, Instant at, Person person) {
    Opened line = openWithItsAccount(id, person);
    LineStep step = line.line().end(at);
    done(line, "subscription.end", List.of(step));
    return step.after().terminatedAt();
  }

  void giveBack(UUID id) {
    LineRow row = table.line(id, now()).orElseThrow();
    stock.leaveAfterUse(row.resources(), row.line().terminatedAt());
  }

  public List<JsonNode> export(UUID after, int size) {
    return transaction.execute(
        status ->
            table.everActive(after, size, now()).stream().map(SubscriptionEvent::facts).toList());
  }

  private LineRow lineOf(UUID id, Person person) {
    return table
        .line(id, now())
        .filter(row -> person.mayOpen(row.line().customerId()))
        .orElseThrow(() -> new LineRefused(Reason.UNKNOWN));
  }

  private Opened openAlone(UUID id, Person person) {
    Instant now = now();
    LineRow row =
        table
            .lineToChange(id, now)
            .filter(found -> person.mayOpen(found.line().customerId()))
            .orElseThrow(() -> new LineRefused(Reason.UNKNOWN));
    BillingAccount account = accountTable.account(row.line().accountId()).orElseThrow();
    return new Opened(row, account, person, now);
  }

  private Opened openWithItsAccount(UUID id, Person person) {
    UUID account = lineOf(id, person).line().accountId();
    BillingAccount locked = accountTable.accountToChange(account).orElseThrow();
    Instant now = now();
    return new Opened(table.lineToChange(id, now).orElseThrow(), locked, person, now);
  }

  private List<LineStep> met(Opened line, LineStep... steps) {
    Subscription after = steps[steps.length - 1].after();
    List<LineRow> rows = table.notOver(line.account().id(), line.now());
    if (rows.size() > SubscriptionTable.MOST_LINES) {
      refuse(
          List.of(
              new Fault(
                  "lines.too-many",
                  "/accountId",
                  "An account has at most 1,000 lines. Open another account.")));
    }
    List<Subscription> lines =
        rows.stream().map(row -> row.line().id().equals(after.id()) ? after : row.line()).toList();
    Set<UUID> left =
        OfferNeeds.unmet(lines, line.now()).stream()
            .map(Subscription::id)
            .collect(Collectors.toSet());
    if (!left.isEmpty()) {
      throw LineRefused.needing(
          rows.stream()
              .filter(row -> left.contains(row.line().id()))
              .map(row -> new LineRefused.Line(row.line().id(), row.resources().name()))
              .toList());
    }
    return List.of(steps);
  }

  private LineView done(Opened line, String action, List<LineStep> steps) {
    Subscription after = steps.getLast().after();
    LineRow row = line.row().after(after);
    BillingAccount account = line.account();
    table.save(steps, line.person().staff(), line.now());
    if (after.state() == SubscriptionState.CANCELLED) {
      stock.leaveUnused(new Parts(row.resources().numberId(), row.resources().simId(), null));
    }
    audit.record(
        Change.of(action, "subscription", after.id().toString())
            .from(values(steps.getFirst().before()))
            .to(values(after)));
    outbox.publish(
        Accounts.TOPIC,
        steps.stream()
            .filter(step -> step.after().activatedAt() != null)
            .map(step -> SubscriptionEvent.of(step, row, line.account(), line.now()))
            .toList());
    boolean lastOne = after.state().isOver() && !accountTable.lines(account.id()).living();
    return view(
        row, lastOne ? accounts.settle(account, AccountState.FINAL_BILLING, line.now()) : account);
  }

  private LineView view(LineRow row, BillingAccount account) {
    UUID id = row.line().id();
    List<LineView.Order> open = orders.openOrdersOf(id);
    LineRow shown =
        open.stream().anyMatch(LineView.Order::waiting) ? withWhatWaits(row, account) : row;
    return new LineView(shown, account, open, table.history(id));
  }

  private LineRow withWhatWaits(LineRow row, BillingAccount account) {
    List<Planned> planned =
        orders.planned(account.id()).stream()
            .filter(change -> row.line().id().equals(change.item().lineId()))
            .filter(change -> change.item().action() == OrderAction.MODIFY)
            .toList();
    Map<UUID, OfferVersion> versions =
        offers.versions(planned.stream().map(change -> change.item().offerId()).toList()).stream()
            .collect(Collectors.toMap(OfferVersion::id, version -> version));
    Subscription changed =
        OrderScene.withPlanned(List.of(row.line()), planned, versions, now()).getFirst();
    return row.after(
        new Subscription(
            row.line().id(),
            row.line().accountId(),
            row.line().customerId(),
            row.line().version(),
            row.line().state(),
            row.line().reasons(),
            row.line().restriction(),
            row.line().activatedAt(),
            row.line().terminateAt(),
            row.line().terminatedAt(),
            changed.items()));
  }

  private BillingAccount accountOf(UUID id, Person person) {
    return accountTable
        .account(id)
        .filter(account -> person.mayOpen(account.customerId()))
        .orElseThrow(() -> new LineRefused(Reason.ACCOUNT_UNKNOWN));
  }

  private static void refuse(List<Fault> faults) {
    if (!faults.isEmpty()) {
      throw LineRefused.because(Reason.INVALID, faults);
    }
  }

  private Instant now() {
    return clock.instant().truncatedTo(ChronoUnit.MILLIS);
  }

  private static Instant midnight(BillingAccount account, LocalDate day) {
    return day.atStartOfDay(ZoneId.of(account.zone())).toInstant();
  }

  private static Map<String, Object> values(Subscription line) {
    Map<String, Object> values = new HashMap<>();
    values.put("accountId", line.accountId().toString());
    values.put("state", line.state().name());
    values.put("reasons", line.reasons().stream().map(Enum::name).sorted().toList());
    values.put("terminateAt", line.terminateAt() == null ? null : line.terminateAt().toString());
    values.put("offers", line.items().stream().map(Subscriptions::offer).toList());
    return values;
  }

  private static String offer(LineItem item) {
    return item.offer().code()
        + " from "
        + item.from()
        + (item.to() == null ? "" : " to " + item.to());
  }
}
