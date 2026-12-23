package dev.chargeline.platform.web;

import static dev.chargeline.platform.test.TestIdentity.LARKFIELD;
import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.test.LocalServices;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@ContextConfiguration(initializers = LocalServices.class)
class DatabaseSettingsIT {

  @Autowired private JdbcTemplate template;
  @Autowired private TransactionTemplate transaction;
  @Autowired private JdbcClient database;
  @Autowired private Environment settings;

  @Test
  void aBatchIsOneStatement() {
    List<Integer> single = lengthsOfTheStatement(1);
    List<Integer> batch = lengthsOfTheStatement(4);

    assertThat(batch).hasSize(4);
    assertThat(Set.copyOf(batch)).hasSize(1);
    assertThat(batch.getFirst()).isGreaterThan(single.getFirst());
  }

  private List<Integer> lengthsOfTheStatement(int rows) {
    UUID batch = UUID.randomUUID();
    return TenantContext.call(
        LARKFIELD,
        () ->
            transaction.execute(
                status -> {
                  template.batchUpdate(
                      "insert into probe (tenant_id, id, label)"
                          + " values (?, ?, ? || length(current_query()))",
                      IntStream.range(0, rows)
                          .mapToObj(row -> new Object[] {LARKFIELD, UUID.randomUUID(), batch + " "})
                          .toList());
                  return database
                      .sql(
                          "select split_part(label, ' ', 2)::int from probe where label like ? || '%'")
                      .param(batch.toString())
                      .query(Integer.class)
                      .list();
                }));
  }

  @Test
  void noSessionWaitsForEver() {
    assertThat(setting("idle_in_transaction_session_timeout")).isEqualTo("1min");
    assertThat(setting("transaction_timeout")).isEqualTo("15min");
    assertThat(setting("lock_timeout")).isEqualTo("3s");
  }

  @Test
  void jpaIsSetForBatchesAndClosesWithTheTransaction() {
    assertThat(settings.getProperty("spring.jpa.open-in-view")).isEqualTo("false");
    String hibernate = "spring.jpa.properties.hibernate.";
    assertThat(settings.getProperty(hibernate + "jdbc.batch_size")).isEqualTo("50");
    assertThat(settings.getProperty(hibernate + "order_inserts")).isEqualTo("true");
    assertThat(settings.getProperty(hibernate + "order_updates")).isEqualTo("true");
    assertThat(settings.getProperty(hibernate + "query.fail_on_pagination_over_collection_fetch"))
        .isEqualTo("true");
    assertThat(settings.getProperty(hibernate + "default_batch_fetch_size")).isEqualTo("100");
  }

  private String setting(String name) {
    return database.sql("select current_setting(?)").param(name).query(String.class).single();
  }
}
