package dev.chargeline.commerce.application;

import dev.chargeline.commerce.application.StockTable.Kind;
import dev.chargeline.commerce.application.Subscriptions.Person;
import dev.chargeline.commerce.domain.Fault;
import dev.chargeline.commerce.domain.LineRefused;
import dev.chargeline.commerce.domain.LineRefused.Reason;
import dev.chargeline.commerce.domain.LineRules.Parts;
import dev.chargeline.commerce.domain.OrderItem;
import dev.chargeline.commerce.domain.StockFile;
import dev.chargeline.commerce.domain.StockFile.Card;
import dev.chargeline.platform.messaging.Audit;
import dev.chargeline.platform.messaging.Change;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class Stock {

  public record Kept(UUID id, String name, String state, Instant until, UUID line) {}

  public record Held(Instant until, List<Kept> numbers) {}

  public record Imported(int added, int known) {}

  private static final Duration HOLD = Duration.ofMinutes(30);
  private static final Duration QUARANTINE = Duration.ofDays(90);

  private final StockTable table;
  private final TransactionTemplate transaction;
  private final Audit audit;
  private final Clock clock;

  Stock(StockTable table, TransactionTemplate transaction, Audit audit, Clock clock) {
    this.table = table;
    this.transaction = transaction;
    this.audit = audit;
    this.clock = clock;
  }

  public List<Kept> numbers(String state, String ending, UUID after, int size) {
    return transaction.execute(status -> table.page(Kind.NUMBER, state, ending, after, size));
  }

  public List<Kept> cards(String state, String ending, UUID after, int size) {
    return transaction.execute(status -> table.page(Kind.SIM, state, ending, after, size));
  }

  public Held reserve(String number, String person) {
    Instant now = now();
    Instant until = now.plus(HOLD);
    return held(until, () -> table.reserve(number, until, person, now));
  }

  public Held reserve(int count, String person) {
    Instant now = now();
    Instant until = now.plus(HOLD);
    return held(until, () -> table.reserve(count, until, person, now));
  }

  private Held held(Instant until, Supplier<List<Kept>> pick) {
    List<Kept> numbers = transaction.execute(status -> pick.get());
    if (numbers.isEmpty()) {
      throw new LineRefused(Reason.NUMBER_NOT_AVAILABLE);
    }
    return new Held(until, numbers);
  }

  public Imported importNumbers(String csv) {
    List<String> numbers = StockFile.numbers(csv);
    return transaction.execute(
        status -> told("number.import", numbers.getFirst(), table.addNumbers(numbers)));
  }

  public Imported importCards(String csv) {
    List<Card> cards = StockFile.cards(csv);
    return transaction.execute(
        status -> {
          Imported imported = table.addCards(cards);
          List<Fault> faults =
              table.placesThatDiffer(cards).stream()
                  .map(
                      place ->
                          new Fault(
                              "sim.differs",
                              "/" + (place + 1),
                              "This card number or SUPI is known with another partner."))
                  .toList();
          if (!faults.isEmpty()) {
            throw LineRefused.because(Reason.IMPORT_INVALID, faults);
          }
          return told("sim.import", cards.getFirst().iccid(), imported);
        });
  }

  private Imported told(String action, String first, Imported imported) {
    audit.record(
        Change.of(action, "stock", first)
            .to(Map.of("added", imported.added(), "known", imported.known())));
    return imported;
  }

  void assign(UUID order, Parts parts) {
    if (!table.assign(Kind.NUMBER, parts.numberId(), holder(order))) {
      throw new LineRefused(Reason.NUMBER_NOT_AVAILABLE);
    }
    if (!table.assign(Kind.SIM, parts.simId(), holder(order))) {
      throw new LineRefused(Reason.SIM_NOT_AVAILABLE);
    }
  }

  void exchangeNumber(UUID before, UUID wanted, String person, Instant now) {
    if (!table.assignFree(Kind.NUMBER, wanted, person, now)) {
      throw new LineRefused(Reason.NUMBER_NOT_AVAILABLE);
    }
    table.leave(before, null, null);
  }

  void exchangeCard(UUID before, UUID wanted, String person, Instant now) {
    if (!table.assignFree(Kind.SIM, wanted, person, now)) {
      throw new LineRefused(Reason.SIM_NOT_AVAILABLE);
    }
    table.leave(null, before, null);
  }

  void leaveUnused(Parts parts) {
    table.leave(parts.numberId(), parts.simId(), null);
  }

  Set<UUID> hold(
      UUID order, List<OrderItem> before, List<OrderItem> wanted, Person person, Instant now) {
    String holder = holder(order);
    Instant until = now.plus(HOLD);
    Set<UUID> held =
        new HashSet<>(
            table.hold(
                Kind.NUMBER, numbers(before), numbers(wanted), holder, person.id(), until, now));
    held.addAll(
        table.hold(Kind.SIM, cards(before), cards(wanted), holder, person.id(), until, now));
    return held;
  }

  Set<UUID> keep(UUID order, List<OrderItem> items, Instant now) {
    Set<UUID> kept = new HashSet<>(table.keep(Kind.NUMBER, numbers(items), holder(order), now));
    kept.addAll(table.keep(Kind.SIM, cards(items), holder(order), now));
    return kept;
  }

  private static String holder(UUID order) {
    return "order:" + order;
  }

  private static Set<UUID> numbers(List<OrderItem> items) {
    return ids(items, Parts::numberId);
  }

  private static Set<UUID> cards(List<OrderItem> items) {
    return ids(items, Parts::simId);
  }

  private static Set<UUID> ids(List<OrderItem> items, Function<Parts, UUID> which) {
    return items.stream()
        .map(OrderItem::parts)
        .map(which)
        .filter(Objects::nonNull)
        .collect(Collectors.toSet());
  }

  void leaveAfterUse(LineRow.Resources resources, Instant end) {
    table.leave(resources.numberId(), resources.simId(), end.plus(QUARANTINE));
  }

  private Instant now() {
    return clock.instant().truncatedTo(ChronoUnit.MILLIS);
  }
}
