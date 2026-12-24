package dev.chargeline.commerce.application;

import dev.chargeline.commerce.application.Subscriptions.Person;
import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.web.TenantDirectory;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.MultiGauge;
import io.micrometer.core.instrument.Tags;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class LineKeeper {

  private static final Logger LOG = LoggerFactory.getLogger(LineKeeper.class);
  private static final Person KEEPER = new Person("commerce", null);
  private static final UUID BEFORE_ALL = new UUID(0, 0);
  private static final String AVAILABLE = "AVAILABLE";

  private final TenantDirectory operators;
  private final Subscriptions lines;
  private final StockTable stock;
  private final Orders orders;
  private final TransactionTemplate transaction;
  private final Clock clock;
  private final MultiGauge lineGauge;
  private final MultiGauge numberGauge;
  private final MultiGauge leastGauge;

  LineKeeper(
      TenantDirectory operators,
      Subscriptions lines,
      StockTable stock,
      Orders orders,
      TransactionTemplate transaction,
      Clock clock,
      MeterRegistry metrics) {
    this.operators = operators;
    this.lines = lines;
    this.stock = stock;
    this.orders = orders;
    this.transaction = transaction;
    this.clock = clock;
    this.lineGauge = MultiGauge.builder("cl.subscriptions").register(metrics);
    this.numberGauge = MultiGauge.builder("cl.numbers").register(metrics);
    this.leastGauge = MultiGauge.builder("cl.numbers.available.least").register(metrics);
  }

  public void work() {
    Map<String, Long> lineCounts = new HashMap<>();
    Map<String, Long> numberCounts = new HashMap<>();
    Long least = null;
    for (Optional<UUID> operator = operators.after(BEFORE_ALL);
        operator.isPresent();
        operator = operators.after(operator.get())) {
      StockTable.Counts counts = workFor(operator.get());
      counts.lines().forEach((state, count) -> lineCounts.merge(state, count, Long::sum));
      counts.numbers().forEach((state, count) -> numberCounts.merge(state, count, Long::sum));
      if (!counts.numbers().isEmpty()) {
        long free = counts.numbers().getOrDefault(AVAILABLE, 0L);
        least = least == null ? free : Math.min(least, free);
      }
    }
    lineGauge.register(rows(lineCounts), true);
    numberGauge.register(rows(numberCounts), true);
    leastGauge.register(
        least == null ? List.of() : List.of(MultiGauge.Row.of(Tags.empty(), least)), true);
  }

  private StockTable.Counts workFor(UUID operator) {
    try {
      return TenantContext.call(operator, this::workForOne);
    } catch (RuntimeException failed) {
      LOG.error("The lines of operator {} wait for the next minute", operator, failed);
      return new StockTable.Counts(Map.of(), Map.of());
    }
  }

  private StockTable.Counts workForOne() {
    transaction.executeWithoutResult(status -> stock.freeWhatIsOver(clock.instant()));
    orders.deleteOldDrafts();
    for (List<UUID> due = lines.due(BEFORE_ALL); !due.isEmpty(); due = lines.due(due.getLast())) {
      due.forEach(this::end);
    }
    return transaction.execute(status -> stock.counts());
  }

  private void end(UUID line) {
    try {
      lines.end(line, KEEPER);
    } catch (RuntimeException failed) {
      LOG.error("Line {} did not end on its day and is tried again", line, failed);
    }
  }

  private static List<MultiGauge.Row<?>> rows(Map<String, Long> counts) {
    return counts.entrySet().stream()
        .<MultiGauge.Row<?>>map(
            entry -> MultiGauge.Row.of(Tags.of("state", entry.getKey()), entry.getValue()))
        .toList();
  }
}
