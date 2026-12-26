package dev.chargeline.platform.messaging;

import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.web.TenantDirectory;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.function.IntSupplier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

final class Housekeeping {

  private static final int CHUNK = 5000;
  private static final Duration OUTBOX_KEPT = Duration.ofDays(3);
  private static final Duration INBOX_KEPT = Duration.ofDays(60);

  private final JdbcClient database;
  private final TransactionTemplate transaction;
  private final TenantDirectory tenants;
  private final Clock clock;
  private final Clock clockOfTheRelay;

  Housekeeping(
      JdbcClient database,
      TransactionTemplate transaction,
      TenantDirectory tenants,
      Clock clock,
      Clock clockOfTheRelay) {
    this.database = database;
    this.transaction = transaction;
    this.tenants = tenants;
    this.clock = clock;
    this.clockOfTheRelay = clockOfTheRelay;
  }

  void tidy() {
    Instant now = clock.instant();
    inChunks(() -> publishedBefore(clockOfTheRelay.instant().minus(OUTBOX_KEPT)));
    Instant forgotten = now.minus(INBOX_KEPT);
    for (Optional<String> consumer = consumerAfter("");
        consumer.isPresent();
        consumer = consumerAfter(consumer.get())) {
      String name = consumer.get();
      inChunks(() -> receivedBefore(name, forgotten));
    }
    for (Optional<UUID> tenant = tenants.after(new UUID(0, 0));
        tenant.isPresent();
        tenant = tenants.after(tenant.get())) {
      TenantContext.call(
          tenant.get(),
          () -> {
            inChunks(() -> answersExpiredBefore(now));
            return null;
          });
    }
  }

  private void inChunks(IntSupplier chunk) {
    int gone;
    do {
      gone = transaction.execute(status -> isMyTurn() ? chunk.getAsInt() : 0);
    } while (gone > 0);
  }

  private boolean isMyTurn() {
    return database
        .sql("select pg_try_advisory_xact_lock(hashtext('housekeeping'), 0)")
        .query(Boolean.class)
        .single();
  }

  private int publishedBefore(Instant moment) {
    return database
        .sql(
            """
            delete from outbox_event
             where id in (select id from outbox_event
                           where published_at is not null order by id limit ?)
               and published_at < ?
            """)
        .params(CHUNK, Timestamp.from(moment))
        .update();
  }

  private Optional<String> consumerAfter(String name) {
    return database
        .sql("select consumer from inbox_message where consumer > ? order by consumer limit 1")
        .param(name)
        .query(String.class)
        .optional();
  }

  private int receivedBefore(String consumer, Instant moment) {
    return database
        .sql(
            """
            delete from inbox_message
             where consumer = ?
               and message_id in (select message_id from inbox_message
                                   where consumer = ? and message_id < ? and received_at < ?
                                   order by message_id limit ?)
            """)
        .params(
            consumer,
            consumer,
            new UUID(moment.toEpochMilli() << 16, 0),
            Timestamp.from(moment),
            CHUNK)
        .update();
  }

  private int answersExpiredBefore(Instant moment) {
    return database
        .sql(
            """
            delete from idempotency_record
             where (principal, key) in (select principal, key from idempotency_record
                                         where expires_at < ? order by expires_at limit ?)
               and expires_at < ?
            """)
        .params(Timestamp.from(moment), CHUNK, Timestamp.from(moment))
        .update();
  }
}
