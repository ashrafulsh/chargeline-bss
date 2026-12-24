package dev.chargeline.commerce.application;

import dev.chargeline.commerce.application.StockTable.Kind;
import dev.chargeline.commerce.domain.Fault;
import dev.chargeline.commerce.domain.LineRefused;
import dev.chargeline.commerce.domain.LineRefused.Reason;
import dev.chargeline.commerce.domain.LineRules.Parts;
import dev.chargeline.commerce.domain.StockFile;
import dev.chargeline.commerce.domain.StockFile.Card;
import dev.chargeline.platform.messaging.Audit;
import dev.chargeline.platform.messaging.Change;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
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

  void take(Parts parts, String person, Instant now) {
    if (parts.numberId() == null) {
      return;
    }
    if (!table.takeNumber(parts.numberId(), person, now)) {
      throw new LineRefused(Reason.NUMBER_NOT_AVAILABLE);
    }
    if (!table.takeSim(parts.simId())) {
      throw new LineRefused(Reason.SIM_NOT_AVAILABLE);
    }
  }

  void leaveUnused(LineRow.Resources resources) {
    table.leave(resources.numberId(), resources.simId(), null);
  }

  void leaveAfterUse(LineRow.Resources resources, Instant end) {
    table.leave(resources.numberId(), resources.simId(), end.plus(QUARANTINE));
  }

  private Instant now() {
    return clock.instant().truncatedTo(ChronoUnit.MILLIS);
  }
}
