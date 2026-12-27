package dev.chargeline.platform.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.chargeline.platform.core.Uuid7;
import dev.chargeline.platform.test.TestIdentity;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class MonthCrossingIT extends MessagingTest {

  @Test
  void everyMonthHasItsOwnPartitionAndTheRestIsNeverLost() {
    List<String> moments =
        List.of(
            "2057-01-31T22:59:00Z",
            "2057-02-01T00:01:00Z",
            "2057-03-01T00:00:00Z",
            "2057-04-30T23:59:59.999999Z",
            "2057-05-15T12:00:00Z",
            "2057-06-30T23:00:00Z");
    for (String moment : moments) {
      at(moment).ensure();
      UUID row = happened(moment);
      assertThat(partitionOf(row))
          .isEqualTo("probe_month_" + moment.substring(0, 7).replace('-', '_'));
    }
    assertThat(outside()).isZero();

    UUID early = happened("2057-12-31T23:30:00Z");
    assertThat(partitionOf(early)).isEqualTo("probe_month_rest");
    assertThat(outside()).isEqualTo(1);

    CompletableFuture.allOf(
            Stream.generate(() -> CompletableFuture.runAsync(at("2057-12-31T23:40:00Z")::ensure))
                .limit(4)
                .toArray(CompletableFuture[]::new))
        .join();
    assertThat(partitionOf(early)).isEqualTo("probe_month_2057_12");
    assertThat(note(early)).isEqualTo("nothing");
    assertThat(outside()).isZero();
  }

  @Test
  void aNewMonthGetsPlansThatFitEveryOperator() {
    at("2058-01-15T00:00:00Z").ensure();

    assertThat(
            database
                .sql(
                    """
                    select part.relid::text
                      from pg_partition_tree('probe_month') part
                      join pg_attribute a on a.attrelid = part.relid and a.attname = 'tenant_id'
                     where a.attstattarget is distinct from 0
                    """)
                .query(String.class)
                .list())
        .isEmpty();
  }

  @Test
  void theServiceMayAskForMonthsAndNothingMore() {
    at("2057-01-01T00:00:00Z").ensure();

    assertThatThrownBy(() -> ensured("probe_effect", "2057-01-01")).hasMessageContaining("months");
    assertThatThrownBy(() -> ensured("probe_month", "9999-01-01")).hasMessageContaining("months");
    assertThatThrownBy(
            () -> database.sql("select count(*) from probe_month_rest").query().singleValue())
        .hasMessageContaining("probe_month_rest");
    assertThat(database.sql("select count(*) from probe_month").query(Long.class).single())
        .as("rows without an operator")
        .isZero();
  }

  private void ensured(String table, String until) {
    database
        .sql("select ensure_month_partitions(?::regclass, date '2057-01-01', ?::date)")
        .params(table, until)
        .query()
        .listOfRows();
  }

  private MonthPartitions at(String moment) {
    return at(moment, new SimpleMeterRegistry());
  }

  private MonthPartitions at(String moment, MeterRegistry metrics) {
    return new MonthPartitions(
        database, metrics, Clock.fixed(Instant.parse(moment), ZoneOffset.UTC));
  }

  private double outside() {
    MeterRegistry metrics = new SimpleMeterRegistry();
    at("2057-01-01T00:00:00Z", metrics).measure();
    return metrics.get("cl.default.partition.rows").tag("table", "probe_month").gauge().value();
  }

  private UUID happened(String moment) {
    UUID id = Uuid7.at(Instant.now());
    effects.inTenant(
        () ->
            database
                .sql("insert into probe_month (tenant_id, id, happened_at) values (?, ?, ?)")
                .params(TestIdentity.LARKFIELD, id, Timestamp.from(Instant.parse(moment)))
                .update());
    return id;
  }

  private String partitionOf(UUID row) {
    return ofRow("tableoid::regclass::text", row);
  }

  private String note(UUID row) {
    return ofRow("note", row);
  }

  private String ofRow(String column, UUID row) {
    return effects.inTenant(
        () ->
            database
                .sql("select " + column + " from probe_month where id = ?")
                .param(row)
                .query(String.class)
                .single());
  }
}
