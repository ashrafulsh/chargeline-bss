package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.platform.test.LocalServices;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.node.ObjectNode;

class DatabaseAwayIT extends NetworkTest {

  private final JdbcTemplate server =
      new JdbcTemplate(
          new DriverManagerDataSource(
              LocalServices.postgres().url("postgres"),
              "postgres",
              LocalServices.postgres().superuserPassword()));

  @AfterEach
  void theDatabaseIsBack() {
    server.execute("alter database charging allow_connections true");
  }

  @Test
  void theNetworkHearsItWithinASecondAndTheUseComesLater() {
    itIs("2027-01-05T10:00:00Z");
    UUID line = lineWith("0.00", 100, false, "0");
    Reply created = open(line);
    ObjectNode report = asking(using(report(2), 10, 1, MIB), 10);

    server.execute("alter database charging allow_connections false");
    server.queryForList(
        "select pg_terminate_backend(pid) from pg_stat_activity where datname = 'charging'");
    long asked = System.nanoTime();
    Reply reply = update(created, report);
    Duration waited = Duration.ofNanos(System.nanoTime() - asked);
    theDatabaseIsBack();

    assertThat(reply.status()).isEqualTo(503);
    assertThat(waited).isLessThan(Duration.ofSeconds(1));
    Reply again = untilTaken(created.location() + "/update", report);
    while (again.status() == 503) {
      again = untilTaken(created.location() + "/update", report);
    }
    assertThat(again.status()).isEqualTo(200);
    assertThat(allowance(line)).startsWith("1048576 10485760 ");
    everythingAddsUp();
  }
}
