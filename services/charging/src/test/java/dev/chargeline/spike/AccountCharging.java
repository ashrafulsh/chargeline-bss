package dev.chargeline.spike;

import dev.chargeline.platform.core.Uuid7;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import javax.sql.DataSource;

final class AccountCharging {

  private final DataSource dataSource;
  private final UUID tenantId;
  private final Clock clock;

  AccountCharging(DataSource dataSource, UUID tenantId, Clock clock) {
    this.dataSource = dataSource;
    this.tenantId = tenantId;
    this.clock = clock;
  }

  long handle(Call call) throws SQLException {
    Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
    try (Connection connection = dataSource.getConnection();
        PreparedStatement statement =
            connection.prepareStatement("select charge_call(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
      statement.setObject(1, tenantId);
      statement.setObject(2, call.accountId());
      statement.setObject(3, call.sessionId());
      statement.setLong(4, call.sequence());
      statement.setString(5, call.kind().name());
      statement.setBytes(6, sha256(call.content()));
      statement.setLong(7, call.usedUnits());
      statement.setLong(8, call.askedUnits());
      statement.setObject(9, now.atOffset(ZoneOffset.UTC));
      statement.setObject(10, Uuid7.at(now));
      statement.setInt(11, Math.floorMod(call.accountId().hashCode(), 12));
      try (ResultSet granted = statement.executeQuery()) {
        granted.next();
        return granted.getLong(1);
      }
    }
  }

  private static byte[] sha256(String content) {
    try {
      return MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.UTF_8));
    } catch (NoSuchAlgorithmException missing) {
      throw new IllegalStateException(missing);
    }
  }
}
