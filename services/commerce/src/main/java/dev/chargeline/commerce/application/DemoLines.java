package dev.chargeline.commerce.application;

import dev.chargeline.commerce.application.Subscriptions.NewLine;
import dev.chargeline.commerce.application.Subscriptions.Person;
import dev.chargeline.commerce.domain.BillingAccount;
import dev.chargeline.commerce.domain.LineRules.Parts;
import dev.chargeline.commerce.domain.OfferVersion.State;
import dev.chargeline.platform.messaging.Audit;
import dev.chargeline.platform.messaging.Outbox;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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

  private record Operator(long firstNumber, long firstCard, List<Line> lines) {}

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
              .toList());

  private static final Operator QUILLON =
      new Operator(
          9995560300L,
          1_000_000_001L,
          List.of(Line.mobile("QW-100001", "QW-UNL-25", "+9995560300")));

  private final DemoOperators operators;
  private final OfferTable offers;
  private final AccountTable accounts;
  private final Stock stock;
  private final Subscriptions lines;
  private final TransactionTemplate transaction;

  DemoLines(
      DemoOperators operators,
      SubscriptionTable table,
      OrderTable orders,
      StockTable stockTable,
      AccountTable accounts,
      CustomerTable customers,
      OfferTable offers,
      PrivateValues values,
      TransactionTemplate transaction,
      Audit audit,
      Outbox outbox) {
    this.operators = operators;
    this.offers = offers;
    this.accounts = accounts;
    this.transaction = transaction;
    this.stock = new Stock(stockTable, transaction, audit, OPENING);
    this.lines =
        new Subscriptions(
            table,
            orders,
            accounts,
            offers,
            new Accounts(accounts, customers, values, transaction, audit, outbox, OPENING),
            stock,
            transaction,
            audit,
            outbox,
            OPENING,
            "direct");
  }

  @EventListener(ApplicationReadyEvent.class)
  void open() {
    operators.fill(
        "lines", Map.of("larkfield", () -> fill(LARKFIELD), "quillon", () -> fill(QUILLON)));
  }

  private boolean fill(Operator operator) {
    return transaction.execute(
        status -> {
          if (!stock.numbers(null, null, null, 1).isEmpty()) {
            return true;
          }
          Map<String, UUID> accountIds =
              accounts.page(new UUID(0, 0), MOST).stream()
                  .collect(Collectors.toMap(BillingAccount::number, BillingAccount::id));
          Map<String, UUID> offerIds =
              offers.page(State.PUBLISHED, "", MOST, OPENING.instant()).stream()
                  .collect(Collectors.toMap(Catalog.Listed::code, offer -> onSale(offer.id())));
          if (!operator.lines().stream()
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
                      lines.create(
                          new NewLine(
                              accountIds.get(line.account()),
                              offerIds.get(line.offer()),
                              parts(line)),
                          SELLER));
          return true;
        });
  }

  private UUID onSale(UUID offering) {
    return offers.history(offering, OPENING.instant()).stream()
        .filter(version -> version.state() == State.PUBLISHED)
        .findFirst()
        .orElseThrow()
        .id();
  }

  private Parts parts(Line line) {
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
