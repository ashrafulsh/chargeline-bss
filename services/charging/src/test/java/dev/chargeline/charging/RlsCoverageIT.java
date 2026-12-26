package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.chargeline.platform.test.LocalServices;
import dev.chargeline.platform.test.RlsCoverage;
import dev.chargeline.platform.test.TestIdentity;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class RlsCoverageIT extends RlsCoverage {

  @Autowired private JdbcClient service;

  @Test
  void theServiceSeesOneNetworkClientAtATimeAndNeverTheList() {
    UUID operator = TestIdentity.LARKFIELD;
    String client = "nf-" + UUID.randomUUID();
    register(client, operator, "ACTIVE");
    register(client + "-old", operator, "BLOCKED");

    assertThat(operatorOf(client)).containsExactly(operator);
    assertThat(operatorOf(client + "-old")).isEmpty();
    assertThat(operatorOf("%")).isEmpty();
    for (String statement :
        List.of(
            "select count(*) from nf_registration",
            "delete from nf_registration",
            "update nf_registration set state = 'BLOCKED'")) {
      assertThatThrownBy(() -> service.sql(statement).update())
          .isInstanceOf(DataAccessException.class)
          .rootCause()
          .hasMessageContaining("permission denied for table nf_registration");
    }
  }

  private List<UUID> operatorOf(String client) {
    return service
        .sql("select tenant_id from network_client(?)")
        .param(client)
        .query(UUID.class)
        .list();
  }

  private static void register(String client, UUID operator, String state) {
    new JdbcTemplate(
            new DriverManagerDataSource(
                LocalServices.postgres().url("charging"),
                "postgres",
                LocalServices.postgres().superuserPassword()))
        .update(
            """
            insert into nf_registration
              (client_id, tenant_id, nf_name, node_functionality, cert_subject, notify_prefix, state)
            values (?, ?, 'Test SMF', 'SMF', 'CN=test', 'https://127.0.0.1/', ?)
            """,
            client,
            operator,
            state);
  }
}
