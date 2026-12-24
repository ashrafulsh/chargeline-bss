package dev.chargeline.platform.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.chargeline.platform.core.FieldCipher.Unreadable;
import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.test.RoundTrips;
import java.time.Clock;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

@Import(RoundTrips.class)
class TenantKeysIT extends RulesTest {

  private static final String MASTER = "a1".repeat(32);

  @Autowired private JdbcClient database;
  @Autowired private TransactionTemplate transaction;
  @Autowired private RoundTrips trips;

  private UUID operator = UUID.randomUUID();

  @Test
  void whoeverComesFirstMakesTheKeysAndAllUseThem() throws InterruptedException {
    List<String> tokens;
    try (ExecutorService processes = Executors.newVirtualThreadPerTaskExecutor()) {
      tokens =
          processes
              .invokeAll(Collections.<Callable<String>>nCopies(8, () -> token(keys(MASTER))))
              .stream()
              .map(Future::resultNow)
              .toList();
    }

    assertThat(tokens).hasSize(8).containsOnly(token(keys(MASTER)));
    assertThat(inside(() -> database.sql("select count(*) from tenant_key").query().singleValue()))
        .isEqualTo(2L);
  }

  @Test
  void keysThatWereNeverStoredAreForgotten() {
    TenantKeys keys = keys(MASTER);
    String lost =
        TenantContext.call(
            operator,
            () ->
                transaction.execute(
                    status -> {
                      status.setRollbackOnly();
                      return hex(keys);
                    }));

    String kept = token(keys);

    assertThat(kept).isNotEqualTo(lost).isEqualTo(token(keys(MASTER)));
  }

  @Test
  void oneTransactionReadsTheKeysOnce() {
    token(keys(MASTER));
    TenantKeys afterAStart = keys(MASTER);

    long read =
        trips.during(
            () ->
                inside(() -> IntStream.range(0, 20).mapToObj(value -> hex(afterAStart)).toList()));

    assertThat(read).isEqualTo(trips.during(() -> token(keys(MASTER))));
  }

  @Test
  void anotherMasterKeyOpensNothing() {
    token(keys(MASTER));

    assertThatThrownBy(() -> token(keys("b2".repeat(32)))).isInstanceOf(Unreadable.class);
  }

  @Test
  void theSameAddressHasAnotherTokenAtAnotherOperator() {
    TenantKeys keys = keys(MASTER);
    String here = token(keys);
    operator = UUID.randomUUID();

    assertThat(token(keys)).isNotEqualTo(here);
  }

  @Test
  void keysNeedTheTransactionThatStoresThem() {
    assertThatThrownBy(() -> TenantContext.call(operator, () -> hex(keys(MASTER))))
        .isInstanceOf(IllegalStateException.class);
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "a1", "not hexadecimal"})
  void withoutAMasterKeyTheServiceDoesNotStartAndSaysWhichFile(String master) {
    assertThatThrownBy(() -> keys(master))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("customer_master_key")
        .hasMessageContaining("scripts/secrets.sh init");
  }

  private TenantKeys keys(String master) {
    return new TenantKeys(database, Clock.systemUTC(), "customer_master_key", master);
  }

  private String token(TenantKeys keys) {
    return inside(() -> hex(keys));
  }

  private <T> T inside(Supplier<T> work) {
    return TenantContext.call(operator, () -> transaction.execute(status -> work.get()));
  }

  private static String hex(TenantKeys keys) {
    return HexFormat.of().formatHex(keys.token("mira@example.com"));
  }
}
