package dev.chargeline.platform.messaging;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class Relay implements Runnable {

  interface Connections {
    Connection open() throws SQLException;
  }

  private static final Logger LOG = LoggerFactory.getLogger(Relay.class);
  private static final int BATCH = 500;
  private static final int ENOUGH_BYTES = 8 * 1024 * 1024;
  private static final Duration BETWEEN_POLLS = Duration.ofMillis(50);
  private static final Duration AFTER_A_FAILURE = Duration.ofSeconds(1);
  private static final String LEAD =
      "select pg_try_advisory_lock(hashtext('outbox-relay'), hashtext(?))";
  private static final String WAITING =
      """
      with waiting as materialized (
        select id, event_id, target, event_key, partition_no,
               headers->>'traceparent' as traceparent,
               jsonb_build_object('id', event_id, 'type', type, 'schemaVersion', schema_version,
                 'tenantId', tenant_id, 'occurredAt',
                 to_char(created_at at time zone 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'),
                 'key', event_key, 'data', payload)::text as body
          from outbox_event
         where destination = ? and published_at is null and not held
         order by id
         limit ?),
      measured as (
        select *, sum(octet_length(body)) over (order by id) as bytes from waiting)
      select id, event_id, target, event_key, partition_no, body, traceparent, bytes >= ?
        from measured
       where bytes - octet_length(body) < ?
       order by id
      """;
  private static final String MARK =
      """
      update outbox_event
         set attempts = attempts + 1,
             published_at = case when id = any(?) then clock_timestamp() end
       where id = any(?)
      """;

  private static final Duration BETWEEN_RELEASES = Duration.ofSeconds(1);
  private static final int FOR_A_RELEASE = 60_000;
  private static final String RELEASE =
      """
      update outbox_event m
         set payload = held_payload(m.type, m.tenant_id, m.payload, m.txid), held = false
       where m.destination = ? and m.held and m.partition_no is not null
         and m.published_at is null
         and m.txid < pg_snapshot_xmin(pg_current_snapshot())
         and m.txid <= coalesce(
           (select min(o.txid) from outbox_event o
             where o.destination = ? and o.published_at is null and not o.held),
           m.txid)
      """;

  private final Connections connections;
  private final Broker broker;

  Relay(Connections connections, Broker broker) {
    this.connections = connections;
    this.broker = broker;
  }

  @Override
  public void run() {
    while (!Thread.currentThread().isInterrupted()) {
      try (Connection connection = connections.open()) {
        while (!takesTheLead(connection)) {
          Thread.sleep(AFTER_A_FAILURE);
        }
        long released = System.nanoTime();
        while (true) {
          Outcome outcome = relayOnce(connection);
          if (System.nanoTime() - released >= BETWEEN_RELEASES.toNanos()) {
            tryToRelease(connection);
            released = System.nanoTime();
          }
          Thread.sleep(pauseAfter(outcome));
        }
      } catch (InterruptedException stopped) {
        Thread.currentThread().interrupt();
      } catch (SQLException | RuntimeException outage) {
        LOG.warn("the relay for {} starts again", broker.destination(), outage);
        rest();
      }
    }
  }

  enum Outcome {
    IDLE,
    BUSY,
    STUCK
  }

  boolean takesTheLead(Connection connection) throws SQLException {
    try (PreparedStatement lead = connection.prepareStatement(LEAD)) {
      lead.setString(1, broker.destination());
      try (ResultSet answer = lead.executeQuery()) {
        return answer.next() && answer.getBoolean(1);
      }
    }
  }

  Outcome relayOnce(Connection connection) throws SQLException {
    Batch batch = waiting(connection);
    List<Broker.Row> rows = batch.rows();
    if (rows.isEmpty()) {
      return Outcome.IDLE;
    }
    Set<Long> sent = broker.send(rows);
    mark(connection, rows, sent);
    if (sent.size() < rows.size()) {
      LOG.warn(
          "{} of {} rows wait for {}",
          rows.size() - sent.size(),
          rows.size(),
          broker.destination());
      broker.repair();
      return Outcome.STUCK;
    }
    return batch.full() ? Outcome.BUSY : Outcome.IDLE;
  }

  private void tryToRelease(Connection connection) throws SQLException {
    int patience = connection.getNetworkTimeout();
    try {
      connection.setNetworkTimeout(Runnable::run, FOR_A_RELEASE);
      release(connection);
    } catch (SQLException failed) {
      if (connection.isClosed()) {
        throw failed;
      }
      LOG.error("held rows for {} stay for now", broker.destination(), failed);
    } finally {
      if (!connection.isClosed()) {
        connection.setNetworkTimeout(Runnable::run, patience);
      }
    }
  }

  int release(Connection connection) throws SQLException {
    try (PreparedStatement release = connection.prepareStatement(RELEASE)) {
      release.setString(1, broker.destination());
      release.setString(2, broker.destination());
      return release.executeUpdate();
    }
  }

  private static Duration pauseAfter(Outcome outcome) {
    return switch (outcome) {
      case BUSY -> Duration.ZERO;
      case IDLE -> BETWEEN_POLLS;
      case STUCK -> AFTER_A_FAILURE;
    };
  }

  private record Batch(List<Broker.Row> rows, boolean full) {}

  private Batch waiting(Connection connection) throws SQLException {
    try (PreparedStatement read = connection.prepareStatement(WAITING)) {
      read.setString(1, broker.destination());
      read.setInt(2, BATCH);
      read.setInt(3, ENOUGH_BYTES);
      read.setInt(4, ENOUGH_BYTES);
      List<Broker.Row> rows = new ArrayList<>();
      boolean enough = false;
      try (ResultSet row = read.executeQuery()) {
        while (row.next()) {
          rows.add(
              new Broker.Row(
                  row.getLong(1),
                  row.getObject(2, UUID.class),
                  row.getString(3),
                  row.getString(4),
                  row.getObject(5, Integer.class),
                  row.getString(6),
                  row.getString(7)));
          enough = row.getBoolean(8);
        }
      }
      return new Batch(rows, enough || rows.size() == BATCH);
    }
  }

  private static void mark(Connection connection, List<Broker.Row> rows, Set<Long> sent)
      throws SQLException {
    try (PreparedStatement mark = connection.prepareStatement(MARK)) {
      mark.setArray(1, connection.createArrayOf("bigint", sent.toArray()));
      mark.setArray(
          2, connection.createArrayOf("bigint", rows.stream().map(Broker.Row::id).toArray()));
      mark.executeUpdate();
    }
  }

  private static void rest() {
    try {
      Thread.sleep(AFTER_A_FAILURE);
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
    }
  }
}
