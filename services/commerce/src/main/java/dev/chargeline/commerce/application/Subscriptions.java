package dev.chargeline.commerce.application;

import dev.chargeline.commerce.application.OrderRow.Target;
import dev.chargeline.commerce.application.OrderTable.Stamp;
import dev.chargeline.commerce.domain.AccountState;
import dev.chargeline.commerce.domain.Barred;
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
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

@Service
public class Subscriptions {

  public enum Start {
    NOW,
    NEXT_CYCLE
  }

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

  public record NewLine(UUID account, UUID offer, Parts parts) {}

  private record Opened(LineRow row, BillingAccount account, Person person, Instant now) {

    Subscription line() {
      return row.line();
    }

    Opened confirmed(Barred barred) {
      return new Opened(row.confirmed(barred), account, person, now);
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

  private static final String DIRECT = "direct";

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
  private final String activation;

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
      Clock clock,
      @Value("${chargeline.activation:}") String activation) {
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
    this.activation = activation;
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

  public LineView create(NewLine wanted, Person person) {
    requireTheSwitch();
    return transaction.execute(status -> activate(accept(wanted, person).line().id(), person));
  }

  public LineView accept(NewLine wanted, Person person) {
    return transaction.execute(
        status -> {
          Instant now = now();
          accountOf(wanted.account(), person);
          BillingAccount account = accountTable.accountToChange(wanted.account()).orElseThrow();
          OfferVersion offer = offers.version(wanted.offer()).orElse(null);
          Buyer buyer = new Buyer(account.kind(), account.segment(), person.channel());
          refuse(LineRules.onANewLine(offer, wanted.parts(), buyer, now));
          if (account.state() == AccountState.CLOSED) {
            throw new LineRefused(Reason.ACCOUNT_CLOSED);
          }
          stock.take(wanted.parts(), person.id(), now);
          Subscription created =
              Subscription.created(
                  Uuid7.at(now),
                  account.id(),
                  account.customerId(),
                  Uuid7.at(now),
                  Offer.of(offer),
                  now);
          LineRow row = LineRow.of(created, wanted.parts());
          if (!table.insert(row, person.staff(), now)) {
            throw new LineRefused(Reason.ACCESS_NOT_AVAILABLE);
          }
          Opened line =
              new Opened(row, accounts.settle(account, AccountState.OPEN, now), person, now);
          return done(line, "subscription.create", met(line, created.accept()));
        });
  }

  public LineView activate(UUID id, Person person) {
    return transaction.execute(
        status -> {
          Opened line = openAlone(id, person);
          return done(line, "subscription.activate", List.of(line.line().activate(line.now())));
        });
  }

  public LineView cancel(UUID id, Person person) {
    return transaction.execute(
        status -> {
          Opened line = openWithItsAccount(id, person);
          return done(line, "subscription.cancel", List.of(line.line().cancel(line.now())));
        });
  }

  public LineView changePlan(UUID id, long version, UUID offer, Start start, Person person) {
    requireTheSwitch();
    return transaction.execute(
        status -> {
          Opened line = openWithItsAccount(id, person);
          Subscription read = line.at(version);
          OfferVersion wanted = offers.version(offer).orElse(null);
          Offer running = read.offerAt(line.now()).orElse(null);
          refuse(LineRules.onAPlanChange(wanted, running, line.buyer(), line.now()));
          Instant change = start == Start.NOW ? line.now() : line.nextCycle();
          return done(
              line,
              "subscription.plan-change",
              met(line, read.changeTo(Uuid7.at(line.now()), Offer.of(wanted), line.now(), change)));
        });
  }

  public LineView addOn(UUID id, long version, UUID offer, Person person) {
    requireTheSwitch();
    return transaction.execute(
        status -> {
          Opened line = openWithItsAccount(id, person);
          OfferVersion wanted = offers.version(offer).orElse(null);
          refuse(LineRules.onAnAddOn(wanted, line.buyer(), line.now()));
          return done(
              line,
              "subscription.add-on",
              met(
                  line,
                  line.at(version)
                      .addOn(
                          Uuid7.at(line.now()), Offer.of(wanted), line.now(), line.nextCycle())));
        });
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
          boolean direct = activation.equals(DIRECT);
          orderTheState(line, target, direct);
          if (direct) {
            Barred barred = step.after().wantedInTheNetwork();
            table.confirm(id, barred);
            line = line.confirmed(barred);
          }
          return done(line, action, List.of(step));
        });
  }

  private void orderTheState(Opened line, Target target, boolean finished) {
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
        order,
        line.row(),
        item,
        target,
        new Stamp(person.channel(), person.staff(), now),
        finished);
    orders.insertTasks(
        order,
        Decomposition.of(
                List.of(new Part(item.id(), item.action(), null, false, null)), () -> Uuid7.at(now))
            .stream()
            .map(task -> applied(task, finished))
            .toList(),
        now);
    outbox.publish(Orders.TOPIC, List.of(OrderEvent.of(orders.order(order).orElseThrow())));
  }

  private static OrderTask applied(OrderTask task, boolean finished) {
    State state =
        switch (task.kind()) {
          case APPLY_STATE -> State.DONE;
          case NETWORK_SET_STATE -> finished ? State.DONE : State.READY;
          default -> finished ? State.DONE : task.state();
        };
    return new OrderTask(task.id(), task.itemId(), task.kind(), state, task.dependsOn());
  }

  public LineView terminate(UUID id, long version, LocalDate lastDay, Person person) {
    requireTheSwitch();
    return transaction.execute(
        status -> {
          Opened line = openWithItsAccount(id, person);
          refuse(LineRules.onAnEnd(lastDay, line.account().today(line.now())));
          Subscription running = line.at(version);
          if (lastDay != null) {
            Instant end = midnight(line.account(), lastDay.plusDays(1));
            return done(line, "subscription.terminate", met(line, running.terminate(end)));
          }
          LineStep planned = running.terminate(line.now());
          return done(
              line, "subscription.terminate", met(line, planned, planned.after().end(line.now())));
        });
  }

  public LineView withdraw(UUID id, long version, Person person) {
    requireTheSwitch();
    return transaction.execute(
        status -> {
          Opened line = openWithItsAccount(id, person);
          return done(
              line, "subscription.withdraw", met(line, line.at(version).withdraw(line.now())));
        });
  }

  List<UUID> due(UUID after) {
    return activation.equals(DIRECT)
        ? transaction.execute(status -> table.due(after, now()))
        : List.of();
  }

  void end(UUID id, Person keeper) {
    transaction.executeWithoutResult(
        status -> {
          Opened line = openWithItsAccount(id, keeper);
          Subscription running = line.line();
          if (running.state() == SubscriptionState.PENDING_TERMINATE
              && !running.terminateAt().isAfter(line.now())) {
            done(line, "subscription.end", List.of(running.end(running.terminateAt())));
          }
        });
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
    if (after.state() == SubscriptionState.TERMINATED) {
      stock.leaveAfterUse(row.resources(), after.terminatedAt());
    } else if (after.state() == SubscriptionState.CANCELLED) {
      stock.leaveUnused(row.resources());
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
    return new LineView(row, account, table.history(row.line().id()));
  }

  private BillingAccount accountOf(UUID id, Person person) {
    return accountTable
        .account(id)
        .filter(account -> person.mayOpen(account.customerId()))
        .orElseThrow(() -> new LineRefused(Reason.ACCOUNT_UNKNOWN));
  }

  private void requireTheSwitch() {
    if (!activation.equals(DIRECT)) {
      throw new LineRefused(Reason.ACTIVATION_AWAY);
    }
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
