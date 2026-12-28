package dev.chargeline.platform.web;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.platform.test.LocalPostgres;
import dev.chargeline.platform.test.LocalServices;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class PlansOfOperatorsIT extends RulesTest {

  private static final UUID LARGE = UUID.randomUUID();

  @BeforeEach
  void aLargeOperator() throws SQLException {
    try (Connection owner = as("commerce_owner");
        Statement statement = owner.createStatement()) {
      statement.execute(
          """
          create table plan_probe (tenant_id uuid not null, id int not null, primary key (tenant_id, id));
          create index plan_probe_tenant on plan_probe (tenant_id);
          insert into plan_probe select '%s', n from generate_series(1, 20000) n;
          select enable_tenant_rls('plan_probe');
          grant select on plan_probe to commerce_app;
          analyze plan_probe
          """
              .formatted(LARGE));
    }
  }

  @AfterEach
  void isGone() throws SQLException {
    try (Connection owner = as("commerce_owner");
        Statement statement = owner.createStatement()) {
      statement.execute("drop table plan_probe");
    }
  }

  @Test
  void aPlanMadeForANewOperatorServesALargeOne() throws SQLException {
    try (Connection app = as("commerce_app");
        Statement statement = app.createStatement()) {
      statement.execute("set plan_cache_mode = force_generic_plan");
      statement.execute("prepare one(int) as select id from plan_probe where id = $1");
      statement.execute("set app.tenant_id = '%s'".formatted(UUID.randomUUID()));
      statement.execute("execute one(7)");
      statement.execute("set app.tenant_id = '%s'".formatted(LARGE));

      StringBuilder plan = new StringBuilder();
      try (ResultSet lines =
          statement.executeQuery("explain (analyze, costs off) execute one(7)")) {
        while (lines.next()) {
          plan.append(lines.getString(1)).append('\n');
        }
      }

      assertThat(plan.toString()).contains("id = $1").doesNotContain("Rows Removed by Filter");
    }
  }

  @Test
  void aTableIsPlannedAsLargeAsItIsForEveryOperator() throws SQLException {
    assertThat(expectedRows(LARGE)).isBetween(19_000L, 21_000L);
    assertThat(expectedRows(UUID.randomUUID())).isBetween(19_000L, 21_000L);
  }

  private static long expectedRows(UUID operator) throws SQLException {
    try (Connection app = as("commerce_app");
        Statement statement = app.createStatement()) {
      statement.execute("set app.tenant_id = '%s'".formatted(operator));
      try (ResultSet plan =
          statement.executeQuery("explain (format json) select id from plan_probe")) {
        plan.next();
        return new ObjectMapper().readTree(plan.getString(1)).at("/0/Plan/Plan Rows").asLong();
      }
    }
  }

  private static Connection as(String role) throws SQLException {
    LocalPostgres postgres = LocalServices.postgres();
    return DriverManager.getConnection(postgres.url("commerce"), role, postgres.password(role));
  }
}
