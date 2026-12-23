package dev.chargeline.spike;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.batch.core.launch.JobOperator;
import org.springframework.batch.core.partition.Partitioner;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.infrastructure.item.ExecutionContext;
import org.springframework.batch.infrastructure.item.ItemWriter;
import org.springframework.batch.infrastructure.item.database.JdbcPagingItemReader;
import org.springframework.batch.infrastructure.item.database.Order;
import org.springframework.batch.infrastructure.item.database.builder.JdbcPagingItemReaderBuilder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;

@EnableAutoConfiguration
public class BillRunChild {

  static final int ALREADY_RUNNING = 3;
  static final int PARTITIONS = 4;

  private static final int WORKERS = 3;
  private static final int ACCOUNTS_PER_TRANSACTION = 10;

  public static void main(String[] arguments) throws Exception {
    int exitCode;
    try (ConfigurableApplicationContext context =
        new SpringApplicationBuilder(BillRunChild.class)
            .web(WebApplicationType.NONE)
            .run(arguments)) {
      UUID tenantId = UUID.fromString(context.getEnvironment().getRequiredProperty("tenant"));
      String run = context.getEnvironment().getRequiredProperty("run");
      exitCode =
          ScopedValue.where(TenantTaskDecorator.TENANT, tenantId).call(() -> bill(context, run));
    }
    System.exit(exitCode);
  }

  private static int bill(ConfigurableApplicationContext context, String run) throws Exception {
    try (Connection owner = context.getBean(DataSource.class).getConnection()) {
      if (!locked(owner, run)) {
        return ALREADY_RUNNING;
      }
      Job job = context.getBean(Job.class);
      JobOperator operator = context.getBean(JobOperator.class);
      JobParameters parameters = new JobParametersBuilder().addString("run", run).toJobParameters();
      JobExecution last =
          context.getBean(JobRepository.class).getLastJobExecution(job.getName(), parameters);
      if (last != null && last.isRunning()) {
        operator.recover(last);
      }
      return operator.start(job, parameters).getStatus().isUnsuccessful() ? 1 : 0;
    }
  }

  private static boolean locked(Connection owner, String run) throws SQLException {
    try (PreparedStatement statement =
        owner.prepareStatement("select pg_try_advisory_lock(hashtextextended(?, 0))")) {
      statement.setString(1, run);
      try (ResultSet answer = statement.executeQuery()) {
        return answer.next() && answer.getBoolean(1);
      }
    }
  }

  @Bean
  PlatformTransactionManager transactionManager(DataSource dataSource) {
    return new JdbcTransactionManager(dataSource) {
      @Override
      protected void prepareTransactionalConnection(
          Connection connection, TransactionDefinition definition) throws SQLException {
        super.prepareTransactionalConnection(connection, definition);
        try (PreparedStatement statement =
            connection.prepareStatement("select set_config('app.tenant_id', ?, true)")) {
          statement.setString(
              1,
              TenantTaskDecorator.TENANT.isBound()
                  ? TenantTaskDecorator.TENANT.get().toString()
                  : "");
          statement.execute();
        }
      }
    };
  }

  @Bean
  Job billRun(JobRepository repository, Step assembleAll) {
    return new JobBuilder("bill-run", repository).start(assembleAll).build();
  }

  @Bean
  Step assembleAll(JobRepository repository, Step assemble) {
    SimpleAsyncTaskExecutor workers = new SimpleAsyncTaskExecutor("bill-run-");
    workers.setConcurrencyLimit(WORKERS);
    workers.setTaskDecorator(new TenantTaskDecorator());
    return new StepBuilder("assemble-all", repository)
        .partitioner("assemble", parts())
        .step(assemble)
        .gridSize(PARTITIONS)
        .taskExecutor(workers)
        .build();
  }

  @Bean
  Step assemble(
      JobRepository repository,
      PlatformTransactionManager transactionManager,
      JdbcPagingItemReader<UUID> accounts,
      ItemWriter<UUID> results) {
    return new StepBuilder("assemble", repository)
        .<UUID, UUID>chunk(ACCOUNTS_PER_TRANSACTION)
        .transactionManager(transactionManager)
        .reader(accounts)
        .writer(results)
        .build();
  }

  @Bean
  @StepScope
  JdbcPagingItemReader<UUID> accounts(
      DataSource dataSource,
      @Value("#{jobParameters['run']}") String run,
      @Value("#{stepExecutionContext['part']}") int part)
      throws Exception {
    return new JdbcPagingItemReaderBuilder<UUID>()
        .name("accounts")
        .dataSource(dataSource)
        .selectClause("select account_id")
        .fromClause("from bill_run_account")
        .whereClause("run_id = cast(:run as uuid) and part = :part")
        .parameterValues(Map.of("run", run, "part", part))
        .sortKeys(Map.of("account_id", Order.ASCENDING))
        .pageSize(ACCOUNTS_PER_TRANSACTION)
        .rowMapper((row, number) -> row.getObject(1, UUID.class))
        .build();
  }

  @Bean
  @StepScope
  ItemWriter<UUID> results(
      JdbcClient database,
      @Value("#{jobParameters['run']}") String run,
      @Value("#{stepExecutionContext['part']}") int part,
      @Value("${delay-millis}") int delayMillis) {
    return accounts -> {
      for (UUID accountId : accounts) {
        Thread.sleep(delayMillis);
        database
            .sql(
                "insert into bill_run_result (tenant_id, run_id, account_id, part, worker)"
                    + " values (?, cast(? as uuid), ?, ?, ?)")
            .params(
                TenantTaskDecorator.TENANT.get(),
                run,
                accountId,
                part,
                Thread.currentThread().getName())
            .update();
      }
    };
  }

  private static Partitioner parts() {
    return gridSize -> {
      Map<String, ExecutionContext> parts = new LinkedHashMap<>();
      for (int part = 0; part < gridSize; part++) {
        ExecutionContext context = new ExecutionContext();
        context.putInt("part", part);
        parts.put("part-" + part, context);
      }
      return parts;
    };
  }
}
