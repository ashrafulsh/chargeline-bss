package dev.chargeline.platform.messaging;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

public final class Inbox {

  private final JdbcClient database;
  private final TransactionTemplate transaction;
  private final Clock clock;

  Inbox(JdbcClient database, TransactionTemplate transaction, Clock clock) {
    this.database = database;
    this.transaction = transaction;
    this.clock = clock;
  }

  public boolean once(String consumer, UUID message, Runnable effect) {
    return transaction.execute(
        status -> {
          boolean isNew = !unseen(consumer, List.of(message)).isEmpty();
          if (isNew) {
            effect.run();
          }
          return isNew;
        });
  }

  Set<UUID> unseen(String consumer, List<UUID> messages) {
    return new HashSet<>(
        database
            .sql(
                """
                insert into inbox_message (consumer, message_id, received_at)
                select ?, id, ? from unnest(?) as id order by id
                on conflict do nothing
                returning message_id
                """)
            .params(consumer, Timestamp.from(clock.instant()), messages.toArray(UUID[]::new))
            .query(UUID.class)
            .list());
  }
}
