package dev.chargeline.insight;

import static org.awaitility.Awaitility.await;

import dev.chargeline.insight.application.Archive;
import dev.chargeline.insight.domain.Recorded;
import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.messaging.Audit;
import dev.chargeline.platform.messaging.Change;
import dev.chargeline.platform.test.LocalServices;
import dev.chargeline.platform.test.RoundTrips;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(
    webEnvironment = WebEnvironment.RANDOM_PORT,
    properties = {
      "chargeline.insight.anchors=target/audit-anchors",
      "chargeline.insight.trace-address=http://tracing.test/find?id={traceId}"
    })
@AutoConfigureRestTestClient
@Import(RoundTrips.class)
@ContextConfiguration(initializers = LocalServices.class)
abstract class InsightTest {

  static final Duration PATIENCE = Duration.ofSeconds(20);

  @Autowired RestTestClient client;
  @Autowired RoundTrips trips;
  @Autowired JdbcClient database;
  @Autowired TransactionTemplate transaction;
  @Autowired Archive archive;
  @Autowired Audit audit;
  UUID operator;

  @BeforeEach
  void aNewOperator() {
    operator = newOperator("Europe/Berlin");
  }

  static UUID newOperator(String zone) {
    UUID id = UUID.randomUUID();
    owner()
        .update(
            "insert into tenant (id, slug, name, currency, zone, number_prefix)"
                + " values (?, ?, 'Test', 'EUR', ?, 'TT')",
            id,
            slugOf(id),
            zone);
    return id;
  }

  static String slugOf(UUID operator) {
    return "t" + operator.toString().substring(0, 13);
  }

  static JdbcTemplate owner() {
    return new JdbcTemplate(
        new DriverManagerDataSource(
            LocalServices.postgres().url("insight"),
            "postgres",
            LocalServices.postgres().superuserPassword()));
  }

  <T> T inside(UUID operator, Supplier<T> work) {
    return TenantContext.call(operator, () -> transaction.execute(status -> work.get()));
  }

  void keep(UUID operator, List<Recorded> entries) {
    inside(
        operator,
        () -> {
          archive.keep(entries);
          return null;
        });
  }

  void record(UUID operator, Change change) {
    inside(
        operator,
        () -> {
          audit.record(change);
          return null;
        });
  }

  long archived(UUID operator, String service) {
    return owner()
        .queryForObject(
            "select count(*) from audit_archive where tenant_id = ? and service = ?",
            Long.class,
            operator,
            service);
  }

  void awaitArchived(UUID operator, long entries) {
    await().atMost(PATIENCE).until(() -> archived(operator, "insight") == entries);
  }
}
