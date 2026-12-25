package dev.chargeline.commerce.application;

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
  private static final UUID BEFORE_ALL = new UUID(0, 0);
  private static final String AVAILABLE = "AVAILABLE";

  private final TenantDirectory operators;
  private final StockTable stock;
  private final FalloutTable cases;
  private final Orders orders;
  private final OrderEngine engine;
  private final TransactionTemplate transaction;
  private final Clock clock;
  private final MultiGauge lineGauge;
  private final MultiGauge numberGauge;
  private final MultiGauge leastGauge;
  private final MultiGauge caseGauge;
  private final MultiGauge lateGauge;

  LineKeeper(
      TenantDirectory operators,
      StockTable stock,
      FalloutTable cases,
      Orders orders,
      OrderEngine engine,
      TransactionTemplate transaction,
      Clock clock,
      MeterRegistry metrics) {
    this.operators = operators;
    this.stock = stock;
    this.cases = cases;
    this.orders = orders;
    this.engine = engine;
    this.transaction = transaction;
    this.clock = clock;
    this.lineGauge = MultiGauge.builder("cl.subscriptions").register(metrics);
    this.numberGauge = MultiGauge.builder("cl.numbers").register(metrics);
    this.leastGauge = MultiGauge.builder("cl.numbers.available.least").register(metrics);
    this.caseGauge = MultiGauge.builder("cl.fallout.open").register(metrics);
    this.lateGauge = MultiGauge.builder("cl.fallout.overdue").register(metrics);
  }

  private record Counts(StockTable.Counts stock, Map<String, Long> cases, long late) {}

  public void work() {
    Map<String, Long> lineCounts = new HashMap<>();
    Map<String, Long> numberCounts = new HashMap<>();
    Map<String, Long> caseCounts = new HashMap<>();
    long late = 0;
    Long least = null;
    for (Optional<UUID> operator = operators.after(BEFORE_ALL);
        operator.isPresent();
        operator = operators.after(operator.get())) {
      Counts all = workFor(operator.get());
      all.cases().forEach((code, count) -> caseCounts.merge(code, count, Long::sum));
      late += all.late();
      StockTable.Counts counts = all.stock();
      counts.lines().forEach((state, count) -> lineCounts.merge(state, count, Long::sum));
      counts.numbers().forEach((state, count) -> numberCounts.merge(state, count, Long::sum));
      if (!counts.numbers().isEmpty()) {
        long free = counts.numbers().getOrDefault(AVAILABLE, 0L);
        least = least == null ? free : Math.min(least, free);
      }
    }
    lineGauge.register(rows("state", lineCounts), true);
    numberGauge.register(rows("state", numberCounts), true);
    leastGauge.register(
        least == null ? List.of() : List.of(MultiGauge.Row.of(Tags.empty(), least)), true);
    caseGauge.register(rows("code", caseCounts), true);
    lateGauge.register(List.of(MultiGauge.Row.of(Tags.empty(), late)), true);
  }

  private Counts workFor(UUID operator) {
    try {
      return TenantContext.call(operator, this::workForOne);
    } catch (RuntimeException failed) {
      LOG.error("The lines of operator {} wait for the next minute", operator, failed);
      return new Counts(new StockTable.Counts(Map.of(), Map.of()), Map.of(), 0);
    }
  }

  private Counts workForOne() {
    transaction.executeWithoutResult(status -> stock.freeWhatIsOver(clock.instant()));
    orders.deleteOldDrafts();
    engine.startWhatIsDue();
    return transaction.execute(
        status -> new Counts(stock.counts(), cases.openByCode(), cases.overdue(clock.instant())));
  }

  private static List<MultiGauge.Row<?>> rows(String tag, Map<String, Long> counts) {
    return counts.entrySet().stream()
        .<MultiGauge.Row<?>>map(
            entry -> MultiGauge.Row.of(Tags.of(tag, entry.getKey()), entry.getValue()))
        .toList();
  }
}
