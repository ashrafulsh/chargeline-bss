package dev.chargeline.spike;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.transaction.support.TransactionTemplate;

final class BalanceSchema {

  static final UUID TENANT = UUID.fromString("0198f000-0000-7000-8000-000000000001");

  private static final String INVARIANTS = "spike/invariants.sql";
  private static final String CHARGE_CALL = "spike/charge-call.sql";
  private static final String LOCK = " for update";

  private final HikariDataSource dataSource;
  private final JdbcClient database;
  private final TransactionTemplate transaction;

  BalanceSchema(HikariDataSource dataSource) {
    this.dataSource = dataSource;
    this.database = JdbcClient.create(dataSource);
    this.transaction = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
  }

  static HikariDataSource pool(
      String url, String password, int size, int socketTimeout, int lockTimeoutMillis) {
    HikariConfig config = new HikariConfig();
    config.setJdbcUrl(url + "?currentSchema=spike&connectTimeout=2&socketTimeout=" + socketTimeout);
    config.setUsername("charging_owner");
    config.setPassword(password);
    config.setMaximumPoolSize(size);
    config.setConnectionTimeout(2L * lockTimeoutMillis);
    config.setValidationTimeout(250);
    config.setInitializationFailTimeout(-1);
    config.addDataSourceProperty("options", "-c lock_timeout=" + lockTimeoutMillis);
    return new HikariDataSource(config);
  }

  void create() {
    drop();
    ResourceDatabasePopulator script =
        new ResourceDatabasePopulator(new ClassPathResource("spike/balances.sql"));
    script.setSeparator(ScriptUtils.EOF_STATEMENT_SEPARATOR);
    script.execute(dataSource);
    execute(text(CHARGE_CALL));
  }

  void forgetTheLock() {
    String locking = text(CHARGE_CALL);
    if (locking.split(LOCK, -1).length != 2) {
      throw new IllegalStateException("expected one lock in " + CHARGE_CALL);
    }
    execute(locking.replace("create function", "create or replace function").replace(LOCK, ""));
  }

  private void execute(String sql) {
    try (Connection connection = dataSource.getConnection();
        Statement statement = connection.createStatement()) {
      statement.execute(sql);
    } catch (SQLException refused) {
      throw new IllegalStateException(refused);
    }
  }

  void drop() {
    database.sql("drop schema if exists spike cascade").update();
  }

  void allowOverspending() {
    database.sql("alter table bucket drop constraint bucket_not_overspent").update();
  }

  UUID account(long units) {
    UUID accountId = UUID.randomUUID();
    transaction.executeWithoutResult(
        ignored -> {
          enterTenant();
          database
              .sql(
                  "insert into charging_account (tenant_id, id, kind, currency, cycle_day, status)"
                      + " values (?, ?, 'PREPAID', 'EUR', 1, 'ACTIVE')")
              .params(TENANT, accountId)
              .update();
          database
              .sql(
                  "insert into bucket (tenant_id, id, account_id, granted, priority, valid_from,"
                      + " valid_to) values (?, gen_random_uuid(), ?, ?, 1,"
                      + " now() - interval '1 day', now() + interval '30 days')")
              .params(TENANT, accountId, units)
              .update();
        });
    return accountId;
  }

  List<String> missing(List<String> acknowledged) {
    Map<String, String> stored =
        inTenant(
            () ->
                database
                    .sql("select session_id, seq, kind, body ->> 'granted' from charging_operation")
                    .query(BalanceSchema::grantByCall));
    return acknowledged.stream()
        .filter(
            line -> {
              int last = line.lastIndexOf(' ');
              return !line.substring(last + 1).equals(stored.get(line.substring(0, last)));
            })
        .toList();
  }

  void seed(int accounts) {
    transaction.executeWithoutResult(
        ignored -> {
          enterTenant();
          database
              .sql(
                  "insert into charging_account (tenant_id, id, kind, currency, cycle_day, status)"
                      + " select ?, gen_random_uuid(), 'PREPAID', 'EUR', 1 + n % 28, 'ACTIVE'"
                      + " from generate_series(1, ?) n")
              .params(TENANT, accounts)
              .update();
          database
              .sql(
                  "insert into bucket (tenant_id, id, account_id, granted, priority, valid_from,"
                      + " valid_to) select tenant_id, gen_random_uuid(), id,"
                      + " case when p = 2 then 5242880"
                      + " else (array[15728640, 1073741824, 10737418240])[1 + cycle_day % 3] end, p,"
                      + " now() - interval '1 day', now() + interval '30 days'"
                      + " from charging_account cross join generate_series(1, 2) p")
              .update();
        });
    database.sql("vacuum analyze").update();
  }

  List<UUID> accounts(int limit) {
    return inTenant(
        () ->
            database
                .sql("select id from charging_account order by id limit ?")
                .param(limit)
                .query(UUID.class)
                .list());
  }

  long requestsFromTheFuture() {
    return inTenant(
        () ->
            database
                .sql("select count(*) from charging_session where last_request_at > now()")
                .query(Long.class)
                .single());
  }

  void commitWithoutWaiting(boolean wanted) {
    database
        .sql("alter role charging_owner set synchronous_commit = " + (wanted ? "off" : "on"))
        .update();
  }

  void fillEveryBucket() {
    inTenant(
        () ->
            database
                .sql("update bucket set granted = 1000000000000000 where priority = 1")
                .update());
  }

  List<String> broken() {
    return inTenant(
        () ->
            database
                .sql(text(INVARIANTS))
                .query((row, number) -> row.getLong("rows") + " x " + row.getString("broken"))
                .stream()
                .filter(line -> !line.startsWith("0 x "))
                .toList());
  }

  long reserved(UUID accountId) {
    return units("reserved", accountId);
  }

  long used(UUID accountId) {
    return units("used", accountId);
  }

  private long units(String column, UUID accountId) {
    return inTenant(
        () ->
            database
                .sql("select " + column + "::bigint from bucket where account_id = ?")
                .param(accountId)
                .query(Long.class)
                .single());
  }

  <T> T inTenant(Supplier<T> work) {
    return transaction.execute(
        ignored -> {
          enterTenant();
          return work.get();
        });
  }

  private void enterTenant() {
    database
        .sql("select set_config('app.tenant_id', ?, true)")
        .param(TENANT.toString())
        .query()
        .singleValue();
  }

  private static Map<String, String> grantByCall(ResultSet rows) throws SQLException {
    Map<String, String> grants = new HashMap<>();
    while (rows.next()) {
      grants.put(
          rows.getString(1) + " " + rows.getLong(2) + " " + rows.getString(3), rows.getString(4));
    }
    return grants;
  }

  private static String text(String path) {
    try {
      return new ClassPathResource(path).getContentAsString(StandardCharsets.UTF_8);
    } catch (IOException unreadable) {
      throw new UncheckedIOException(unreadable);
    }
  }
}
