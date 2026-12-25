package dev.chargeline.charging.application;

import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.web.TenantDirectory;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tag;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class BookCheck {

  private record Finding(UUID bucketId, String fault) {}

  private static final Logger LOG = LoggerFactory.getLogger(BookCheck.class);
  private static final UUID BEFORE_ALL = new UUID(0, 0);

  private final TenantDirectory operators;
  private final JdbcClient database;
  private final TransactionTemplate transaction;
  private final AtomicInteger wrong;
  private final AtomicInteger unchecked;

  BookCheck(
      TenantDirectory operators,
      JdbcClient database,
      TransactionTemplate transaction,
      MeterRegistry metrics) {
    this.operators = operators;
    this.database = database;
    this.transaction = transaction;
    this.wrong = gauge(metrics, "balances");
    this.unchecked = gauge(metrics, "unchecked_operators");
  }

  public void work() {
    int found = 0;
    int failures = 0;
    for (Optional<UUID> operator = operators.after(BEFORE_ALL);
        operator.isPresent();
        operator = operators.after(operator.get())) {
      try {
        found += TenantContext.call(operator.get(), this::faults);
      } catch (RuntimeException failed) {
        failures++;
        LOG.error("The balances of operator {} were not checked", operator.get(), failed);
      }
    }
    wrong.set(found);
    unchecked.set(failures);
  }

  private int faults() {
    List<Finding> findings =
        transaction.execute(
            status ->
                database
                    .sql("select bucket_id, fault from verify_buckets() limit 100")
                    .query(Finding.class)
                    .list());
    findings.forEach(
        finding ->
            LOG.error(
                "Bucket {} of operator {}: {}",
                finding.bucketId(),
                TenantContext.require(),
                finding.fault()));
    return findings.size();
  }

  private static AtomicInteger gauge(MeterRegistry metrics, String what) {
    return metrics.gauge("cl.bucket.faults", List.of(Tag.of("what", what)), new AtomicInteger());
  }
}
