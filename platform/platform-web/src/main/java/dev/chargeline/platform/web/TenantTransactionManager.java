package dev.chargeline.platform.web;

import dev.chargeline.platform.core.TenantContext;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.TransactionDefinition;

final class TenantTransactionManager extends JdbcTransactionManager {

  TenantTransactionManager(DataSource dataSource) {
    super(dataSource);
  }

  @Override
  protected void prepareTransactionalConnection(
      Connection connection, TransactionDefinition definition) throws SQLException {
    super.prepareTransactionalConnection(connection, definition);
    Optional<UUID> tenant = TenantContext.current();
    if (tenant.isPresent()) {
      try (var setting =
          connection.prepareStatement("select set_config('app.tenant_id', ?, true)")) {
        setting.setString(1, tenant.get().toString());
        setting.execute();
      }
    }
  }
}
