package dev.chargeline.platform.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.platform.core.TenantContext;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

class AuditConcurrencyIT extends MessagingTest {

  @Autowired private Audit audit;
  @Autowired private TransactionTemplate transaction;

  @Test
  void fiftyWritersAtOnceLeaveNoGapAndNoFork() throws Exception {
    UUID tenant = UUID.randomUUID();
    Callable<Void> write =
        () ->
            TenantContext.call(
                tenant,
                () -> {
                  audit.recordAlone(Change.of("plan.change", "plan", "gold"));
                  return null;
                });

    try (ExecutorService writers = Executors.newFixedThreadPool(50)) {
      for (Future<Void> done :
          writers.invokeAll(IntStream.range(0, 50).mapToObj(n -> write).toList())) {
        done.get();
      }
    }

    assertThat(numbers(tenant, "select seq from audit_entry order by seq"))
        .containsExactlyElementsOf(LongStream.rangeClosed(1, 50).boxed().toList());
    assertThat(
            numbers(
                tenant,
                """
                select count(*) from audit_entry entry
                join audit_entry next on next.tenant_id = entry.tenant_id
                  and next.seq = entry.seq + 1 and next.prev_hash = entry.hash and next.at >= entry.at
                """))
        .containsExactly(49L);
  }

  private List<Long> numbers(UUID tenant, String sql) {
    return TenantContext.call(
        tenant, () -> transaction.execute(status -> database.sql(sql).query(Long.class).list()));
  }
}
