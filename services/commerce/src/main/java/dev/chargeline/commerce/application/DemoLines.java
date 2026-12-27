package dev.chargeline.commerce.application;

import dev.chargeline.commerce.application.Subscriptions.Person;
import dev.chargeline.commerce.domain.BillingAccount;
import dev.chargeline.commerce.domain.LineRules.Parts;
import dev.chargeline.commerce.domain.OfferVersion.State;
import dev.chargeline.commerce.domain.OrderAction;
import dev.chargeline.commerce.domain.OrderItem;
import dev.chargeline.commerce.domain.OrderState;
import dev.chargeline.commerce.domain.OrderTask;
import dev.chargeline.platform.core.Uuid7;
import dev.chargeline.platform.messaging.Audit;
import dev.chargeline.platform.messaging.Outbox;
import dev.chargeline.platform.web.TenantDirectory;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@Profile("demo")
class DemoLines {

  private record Line(String account, String offer, String number, String access) {

    static Line mobile(String account, String offer, String number) {
      return new Line(account, offer, number, null);
    }

    static Line fixed(String account, String offer, String access) {
      return new Line(account, offer, null, access);
    }
  }

  private record Operator(long firstNumber, long firstCard, List<Line> lines, List<Line> stuck) {}

  private record Desk(Stock stock, Orders orders, OrderEngine engine, NetworkTasks network) {}

  private static final Clock OPENING =
      Clock.fixed(Instant.parse("2026-10-01T09:00:00Z"), ZoneOffset.UTC);
  private static final Person SELLER = new Person("demo", null);
  private static final int STOCK = 1_000;
  private static final int MOST = 100;

  private static final Operator LARKFIELD =
      new Operator(
          9995550100L,
          1,
          Stream.of(
                  Stream.of(
                      Line.mobile("LK-100001", "LK-POST-20", "+9995550100"),
                      Line.mobile("LK-100002", "LK-PRE-10", "+9995550101"),
                      Line.mobile("LK-100003", "LK-POST-35", "+9995550102"),
                      Line.mobile("LK-100003", "LK-LINE-10", "+9995550112"),
                      Line.mobile("LK-100003", "LK-LINE-10", "+9995550122"),
                      Line.mobile("LK-100004", "LK-POST-20", "+9995550103"),
                      Line.mobile("LK-100005", "LK-POST-20", "+9995550104")),
                  company("LK-200001", 9995550210L, 11, "DOCK-1"),
                  company("LK-200002", 9995550230L, 7, "DOCK-3"),
                  company("LK-200003", 9995550250L, 4, "DOCK-40"))
              .flatMap(lines -> lines)
              .toList(),
          List.of(Line.mobile("LK-100006", "LK-POST-20", "+9995550199")));

  private static final Operator QUILLON =
      new Operator(
          9995560300L,
          1_000_000_001L,
          List.of(Line.mobile("QW-100001", "QW-UNL-25", "+9995560300")),
          List.of());

  private final DemoOperators operators;
  private final OfferTable offers;
  private final AccountTable accounts;
  private final FulfilmentTable work;
  private final TransactionTemplate transaction;
  private final Desk opening;
  private final Desk today;

  DemoLines(
      DemoOperators operators,
      TenantDirectory directory,
      SubscriptionTable lineTable,
      OrderTable orderTable,
      FulfilmentTable work,
      FalloutTable cases,
      StockTable stockTable,
      AccountTable accounts,
      CustomerTable customers,
      OfferTable offers,
      PrivateValues values,
      TaxDisplay tax,
      Network network,
      Notifications notifications,
      TransactionTemplate transaction,
      Audit audit,
      Outbox outbox,
      Clock clock,
      MeterRegistry metrics) {
    this.operators = operators;
    this.offers = offers;
    this.accounts = accounts;
    this.work = work;
    this.transaction = transaction;
    Function<Clock, Desk> at =
        time -> {
          Stock stock = new Stock(stockTable, transaction, audit, time);
          Accounts books =
              new Accounts(accounts, customers, values, transaction, audit, outbox, time);
          Subscriptions lines =
              new Subscriptions(
                  lineTable,
                  orderTable,
                  accounts,
                  offers,
                  books,
                  stock,
                  transaction,
                  audit,
                  outbox,
                  time);
          TaskFlow flow =
              new TaskFlow(
                  work,
                  cases,
                  orderTable,
                  accounts,
                  books,
                  lineTable,
                  lines,
                  stock,
                  outbox,
                  time,
                  metrics);
          OrderEngine engine =
              new OrderEngine(
                  directory,
                  work,
                  flow,
                  orderTable,
                  lines,
                  stock,
                  notifications,
                  transaction,
                  time);
          NetworkTasks tasks =
              new NetworkTasks(
                  work, flow, lineTable, offers, orderTable, network, engine, transaction, time);
          return new Desk(
              stock,
              new Orders(
                  orderTable,
                  lineTable,
                  lines,
                  flow,
                  cases,
                  accounts,
                  customers,
                  offers,
                  values,
                  books,
                  stock,
                  tax,
                  transaction,
                  audit,
                  outbox,
                  time,
                  metrics),
              engine,
              tasks);
        };
    this.opening = at.apply(OPENING);
    this.today = at.apply(clock);
  }

  @EventListener(ApplicationReadyEvent.class)
  void open() {
    operators.fill(
        "lines", Map.of("larkfield", () -> fill(LARKFIELD), "quillon", () -> fill(QUILLON)));
  }

  private boolean fill(Operator operator) {
    return transaction.execute(
        status -> {
          Stock stock = opening.stock();
          if (!stock.numbers(null, null, null, 1).isEmpty()) {
            return true;
          }
          Map<String, UUID> accountIds =
              accounts.page(new UUID(0, 0), MOST).stream()
                  .collect(Collectors.toMap(BillingAccount::number, BillingAccount::id));
          Map<String, UUID> offerIds =
              offers.page(State.PUBLISHED, "", MOST, OPENING.instant()).stream()
                  .collect(Collectors.toMap(Catalog.Listed::code, offer -> onSale(offer.id())));
          if (!Stream.concat(operator.lines().stream(), operator.stuck().stream())
              .allMatch(
                  line ->
                      accountIds.containsKey(line.account())
                          && offerIds.containsKey(line.offer()))) {
            return false;
          }
          stock.importNumbers(file("number", place -> "+" + (operator.firstNumber() + place)));
          stock.importCards(file("iccid,supi", place -> card(operator.firstCard() + place)));
          operator
              .lines()
              .forEach(
                  line ->
                      order(
                          opening,
                          accountIds.get(line.account()),
                          offerIds.get(line.offer()),
                          line,
                          OrderState.COMPLETED));
          operator
              .stuck()
              .forEach(
                  line ->
                      order(
                          today,
                          accountIds.get(line.account()),
                          offerIds.get(line.offer()),
                          line,
                          OrderState.IN_PROGRESS));
          return true;
        });
  }

  private void order(Desk desk, UUID account, UUID offer, Line line, OrderState end) {
    OrderItem wish =
        new OrderItem(
            Uuid7.at(OPENING.instant()),
            OrderAction.ADD,
            offer,
            null,
            parts(desk.stock(), line),
            OrderItem.Start.NOW,
            null);
    Orders orders = desk.orders();
    OrderRow draft = orders.create(account, SELLER).order();
    orders.items(draft.id(), draft.version(), List.of(wish), SELLER);
    OrderRow priced = orders.preview(draft.id(), SELLER).order();
    orders.submit(priced.id(), priced.version(), null, SELLER);
    desk.engine().run(draft.id());
    work.tasks(draft.id()).stream()
        .filter(task -> task.state() == OrderTask.State.RUNNING)
        .forEach(task -> desk.network().work(task.id(), false));
    if (orders.order(draft.id(), SELLER).order().state() != end) {
      throw new IllegalStateException("the order for " + line + " did not end as " + end);
    }
  }

  private UUID onSale(UUID offering) {
    return offers.history(offering, OPENING.instant()).stream()
        .filter(version -> version.state() == State.PUBLISHED)
        .findFirst()
        .orElseThrow()
        .id();
  }

  private static Parts parts(Stock stock, Line line) {
    return line.number() == null
        ? new Parts(null, null, line.access())
        : new Parts(
            stock.reserve(line.number(), SELLER.id()).numbers().getFirst().id(),
            stock.cards("AVAILABLE", null, null, 1).getFirst().id(),
            null);
  }

  private static Stream<Line> company(String account, long firstNumber, int phones, String site) {
    return Stream.concat(
        IntStream.range(0, phones)
            .mapToObj(
                place ->
                    Line.mobile(
                        account,
                        place % 3 == 0 ? "LK-POST-35" : "LK-POST-20",
                        "+" + (firstNumber + place))),
        Stream.of(Line.fixed(account, "LK-BB-250", site)));
  }

  private static String file(String head, IntFunction<String> row) {
    return IntStream.range(0, STOCK)
        .mapToObj(row)
        .collect(Collectors.joining("\n", head + "\n", ""));
  }

  private static String card(long serial) {
    return "8999901%012d,imsi-00101%010d".formatted(serial, serial);
  }
}
