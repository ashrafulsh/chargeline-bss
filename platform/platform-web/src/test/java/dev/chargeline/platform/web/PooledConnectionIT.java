package dev.chargeline.platform.web;

import static dev.chargeline.platform.test.TestIdentity.LARKFIELD;
import static dev.chargeline.platform.test.TestIdentity.QUILLON;
import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.test.LocalServices;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;

@SpringBootTest(
    webEnvironment = WebEnvironment.RANDOM_PORT,
    properties = "spring.datasource.hikari.maximum-pool-size=1")
@ContextConfiguration(initializers = LocalServices.class)
class PooledConnectionIT {

  @Autowired private ProbeRows rows;
  @Autowired private JdbcClient database;

  @Test
  void theNextTenantOnTheSameConnectionSeesNothingOfTheLast() {
    TenantContext.call(LARKFIELD, () -> rows.add("larkfield"));
    int first = TenantContext.call(LARKFIELD, rows::connection);

    assertThat(database.sql("select count(*) from probe").query(Long.class).single()).isZero();
    assertThat(rows.owners()).isEmpty();
    assertThat(TenantContext.call(QUILLON, rows::owners)).doesNotContain(LARKFIELD);
    assertThat(TenantContext.call(QUILLON, rows::connection)).isEqualTo(first);
  }
}
