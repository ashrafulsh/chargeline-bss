package dev.chargeline.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.chargeline.platform.test.ChildJvm;
import dev.chargeline.platform.test.LocalServices;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.jdbc.datasource.init.ScriptUtils;

class BatchRestartSpikeIT {

  private static final int ACCOUNTS = 2_000;
  private static final int DELAY_MILLIS = 3;
  private static final int SLOW_DELAY_MILLIS = 20;
  private static final Path LOG = Path.of("target", "spikes", "s4", "child.log");

  private final UUID tenantId = UUID.randomUUID();
  private final UUID run = UUID.randomUUID();
  private final String url = LocalServices.postgres().url("charging") + "?currentSchema=spike";
  private final SingleConnectionDataSource dataSource =
      new SingleConnectionDataSource(
          url, "charging_owner", LocalServices.postgres().password("charging_owner"), true);
  private final JdbcClient database = JdbcClient.create(dataSource);

  @BeforeEach
  void createRun() {
    database.sql("drop schema if exists spike cascade").update();
    ResourceDatabasePopulator script =
        new ResourceDatabasePopulator(new ClassPathResource("spike/bill-run.sql"));
    script.setSeparator(ScriptUtils.EOF_STATEMENT_SEPARATOR);
    script.execute(dataSource);
    database
        .sql("select set_config('app.tenant_id', ?, false)")
        .param(tenantId.toString())
        .query()
        .singleValue();
    database
        .sql(
            "insert into bill_run_account (tenant_id, run_id, account_id, part)"
                + " select ?, ?, gen_random_uuid(), n % ? from generate_series(1, ?) n")
        .params(tenantId, run, BillRunChild.PARTITIONS, ACCOUNTS)
        .update();
  }

  @AfterEach
  void dropRun() {
    database.sql("drop schema if exists spike cascade").update();
    dataSource.destroy();
  }

  @Test
  void killAndContinue() throws Exception {
    killWhen(() -> results() >= ACCOUNTS * 2 / 5);
    long whenKilled = results();

    assertThat(startAndWait()).isZero();

    assertThat(whenKilled).isBetween(ACCOUNTS * 2L / 5, ACCOUNTS * 3L / 5);
    assertFinishedOnce(2);
  }

  @Test
  void killedTwiceOnceInsideTheLastPartition() throws Exception {
    killWhen(() -> results() >= ACCOUNTS * 2 / 5);
    killWhen(
        () ->
            finishedPartitions() == BillRunChild.PARTITIONS - 1
                && results() >= ACCOUNTS * 4 / 5
                && results() < ACCOUNTS);
    assertThat(finishedPartitions()).isEqualTo(BillRunChild.PARTITIONS - 1);

    assertThat(startAndWait()).isZero();

    assertFinishedOnce(3);
  }

  @Test
  void secondProcessDoesNotTakeOverALiveRun() throws Exception {
    Process first = start(SLOW_DELAY_MILLIS);
    try {
      waitUntil(() -> results() >= ACCOUNTS / 10);

      assertThat(startAndWait()).isEqualTo(BillRunChild.ALREADY_RUNNING);

      assertThat(first.waitFor(60, TimeUnit.SECONDS)).isTrue();
      assertThat(first.exitValue()).isZero();
    } finally {
      first.destroyForcibly().waitFor();
    }
    assertFinishedOnce(1);
  }

  private void assertFinishedOnce(int executions) {
    assertThat(results()).isEqualTo(ACCOUNTS);
    assertThat(count("select count(distinct account_id) from bill_run_result")).isEqualTo(ACCOUNTS);
    assertThat(
            count(
                "select count(*) from bill_run_account a join bill_run_result r"
                    + " using (tenant_id, run_id, account_id, part)"))
        .isEqualTo(ACCOUNTS);
    assertThat(count("select count(*) from batch_job_instance")).isEqualTo(1);
    assertThat(count("select count(*) from batch_job_execution")).isEqualTo(executions);
  }

  private void killWhen(BooleanSupplier reached) throws Exception {
    Process child = start(DELAY_MILLIS);
    try {
      waitUntil(reached);
    } finally {
      child.destroyForcibly().waitFor();
    }
  }

  private int startAndWait() throws Exception {
    Process child = start(DELAY_MILLIS);
    try {
      assertThat(child.waitFor(60, TimeUnit.SECONDS)).isTrue();
      return child.exitValue();
    } finally {
      child.destroyForcibly();
    }
  }

  private Process start(int delayMillis) throws IOException {
    return ChildJvm.start(
        BillRunChild.class,
        LOG,
        Map.of(
            "SPRING_DATASOURCE_URL",
            url,
            "SPRING_DATASOURCE_USERNAME",
            "charging_owner",
            "SPRING_DATASOURCE_PASSWORD",
            LocalServices.postgres().password("charging_owner")),
        List.of(
            "--spring.autoconfigure.exclude="
                + "dev.chargeline.platform.messaging.MessagingAutoConfiguration,"
                + "dev.chargeline.platform.web.TenancyAutoConfiguration,"
                + "dev.chargeline.platform.web.IdentityAutoConfiguration",
            "--spring.flyway.enabled=false",
            "--spring.batch.jdbc.initialize-schema=always",
            "--spring.batch.job.enabled=false",
            "--tenant=" + tenantId,
            "--run=" + run,
            "--delay-millis=" + delayMillis));
  }

  private static void waitUntil(BooleanSupplier reached) {
    await()
        .atMost(Duration.ofSeconds(60))
        .pollInterval(Duration.ofMillis(20))
        .until(reached::getAsBoolean);
  }

  private long results() {
    return count("select count(*) from bill_run_result");
  }

  private long finishedPartitions() {
    return count(
        "select count(distinct step_name) from batch_step_execution"
            + " where step_name like 'assemble:%' and status = 'COMPLETED'");
  }

  private long count(String sql) {
    return database.sql(sql).query(Long.class).single();
  }
}
