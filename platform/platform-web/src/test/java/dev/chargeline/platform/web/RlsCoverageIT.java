package dev.chargeline.platform.web;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.chargeline.platform.test.LocalPostgres;
import dev.chargeline.platform.test.LocalServices;
import dev.chargeline.platform.test.RlsCoverage;
import java.sql.DriverManager;
import java.sql.SQLException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class RlsCoverageIT extends RlsCoverage {

  @ParameterizedTest
  @ValueSource(
      strings = {
        "create table forgotten (tenant_id uuid not null)",
        "create table forgotten (tenant_id uuid not null);"
            + " alter table forgotten enable row level security;"
            + " alter table forgotten force row level security",
        "create table forgotten (tenant_id uuid not null); select enable_tenant_rls('forgotten');"
            + " create policy everybody on forgotten using (true)",
        "create table forgotten (tenant_id uuid not null); select enable_tenant_rls('forgotten');"
            + " alter table forgotten no force row level security"
      })
  void aTableWithAGapIsFound(String gap) throws SQLException {
    LocalPostgres postgres = LocalServices.postgres();
    try (var owner =
            DriverManager.getConnection(
                postgres.url("commerce"), "commerce_owner", postgres.password("commerce_owner"));
        var statement = owner.createStatement()) {
      statement.execute(gap);
      try {
        assertThatThrownBy(this::everyTenantTableIsProtected).hasMessageContaining("forgotten");
      } finally {
        statement.execute("drop table forgotten");
      }
    }
  }
}
