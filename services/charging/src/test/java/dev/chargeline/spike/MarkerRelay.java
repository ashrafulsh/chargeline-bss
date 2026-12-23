package dev.chargeline.spike;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

final class MarkerRelay {

  static final String TOPIC = "spike.charge.v1";

  private static final String WAITING_ROWS =
      "select id, type, partition, txid::text from outbox_event"
          + " where published_at is null and not held order by id limit 500 for update skip locked";
  private static final String MARKERS_WITH_NOTHING_BEFORE_THEM =
      "select id, type, partition, txid::text from outbox_event m"
          + " where published_at is null and held"
          + " and txid < pg_snapshot_xmin(pg_current_snapshot())"
          + " and not exists (select from outbox_event o"
          + " where o.published_at is null and not o.held and o.txid < m.txid)"
          + " order by id for update skip locked";
  private static final String CHARGES_BEFORE =
      "select count(*) from outbox_event where not held and txid < cast(? as xid8)";

  private final JdbcClient database;
  private final TransactionTemplate transaction;
  private final Producer<String, String> producer;

  MarkerRelay(
      JdbcClient database, TransactionTemplate transaction, Producer<String, String> producer) {
    this.database = database;
    this.transaction = transaction;
    this.producer = producer;
  }

  void relayOnce() {
    transaction.executeWithoutResult(ignored -> send(rows(WAITING_ROWS)));
    transaction.executeWithoutResult(ignored -> send(rows(MARKERS_WITH_NOTHING_BEFORE_THEM)));
  }

  private List<Row> rows(String sql) {
    return database
        .sql(sql)
        .query(
            (row, number) ->
                new Row(row.getLong(1), row.getString(2), row.getInt(3), row.getString(4)))
        .list();
  }

  private void send(List<Row> rows) {
    if (rows.isEmpty()) {
      return;
    }
    CompletableFuture.allOf(rows.stream().map(this::send).toArray(CompletableFuture[]::new)).join();
    database
        .sql("update outbox_event set published_at = clock_timestamp() where id in (:ids)")
        .param("ids", rows.stream().map(Row::id).toList())
        .update();
  }

  private CompletableFuture<Void> send(Row row) {
    CompletableFuture<Void> sent = new CompletableFuture<>();
    String value = row.type() + " " + row.txid() + " " + countBefore(row);
    producer.send(
        new ProducerRecord<>(TOPIC, row.partition(), UUID.randomUUID().toString(), value),
        (stored, failure) -> {
          if (failure == null) {
            sent.complete(null);
          } else {
            sent.completeExceptionally(failure);
          }
        });
    return sent;
  }

  private long countBefore(Row row) {
    return row.type().equals("cutoff.reached")
        ? database.sql(CHARGES_BEFORE).param(row.txid()).query(Long.class).single()
        : 0;
  }

  private record Row(long id, String type, int partition, String txid) {}
}
