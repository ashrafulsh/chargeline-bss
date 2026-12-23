package dev.chargeline.platform.messaging;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.MultiGauge;
import io.micrometer.core.instrument.Tags;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import org.springframework.jdbc.core.simple.JdbcClient;

final class MonthPartitions {

  private record Outside(String name, long rows) {}

  private static final int MONTHS_BACK = 4;
  private static final int MONTHS_AHEAD = 3;

  private final JdbcClient database;
  private final Clock clock;
  private final MultiGauge outside;

  MonthPartitions(JdbcClient database, MeterRegistry metrics, Clock clock) {
    this.database = database;
    this.clock = clock;
    this.outside = MultiGauge.builder("cl.default.partition.rows").register(metrics);
  }

  void ensure() {
    LocalDate today = LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
    database
        .sql(
            """
            select ensure_month_partitions(oid::regclass, ?, ?)
              from pg_class
             where relkind = 'p' and relnamespace = 'public'::regnamespace
             order by oid
            """)
        .params(today.minusMonths(MONTHS_BACK), today.plusMonths(MONTHS_AHEAD))
        .query()
        .listOfRows();
  }

  void measure() {
    outside.register(
        database
            .sql("select name, rows from rows_outside_the_months() limit 1000")
            .query(Outside.class)
            .list()
            .stream()
            .map(table -> MultiGauge.Row.of(Tags.of("table", table.name()), table.rows()))
            .toList(),
        true);
  }
}
