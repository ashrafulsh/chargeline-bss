package dev.chargeline.platform.messaging;

import static dev.chargeline.platform.messaging.Effects.numbered;
import static dev.chargeline.platform.messaging.ProbeApplication.FACTS;
import static dev.chargeline.platform.test.TestIdentity.LARKFIELD;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.chargeline.platform.core.Uuid7;
import dev.chargeline.platform.web.TenantDirectory;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

class HousekeepingIT extends MessagingTest {

  @Autowired private TransactionTemplate transaction;
  @Autowired private TenantDirectory tenants;

  @Test
  void onlyRowsThatNobodyNeedsAnyMoreLeave() {
    List<UUID> sent = publish(FACTS, numbered(freshKey(), 3));
    awaitSent(sent, PATIENCE);
    relays.stop();
    List<UUID> waiting = publish(FACTS, numbered(freshKey(), 2));
    Instant now = Instant.now();
    UUID old = received(now.minus(Duration.ofDays(61)), now.minus(Duration.ofDays(61)));
    UUID replayed = received(now.minus(Duration.ofDays(61)), now);
    UUID young = received(now.minus(Duration.ofDays(59)), now.minus(Duration.ofDays(59)));

    tidyAt(now);
    assertThat(inbox(old)).isZero();
    assertThat(inbox(replayed)).isEqualTo(1);
    assertThat(inbox(young)).isEqualTo(1);

    tidyAt(now.plus(Duration.ofDays(3)).minusSeconds(60));
    assertThat(outbox(sent)).isEqualTo(3);

    tidyAt(now.plus(Duration.ofDays(3)).plusSeconds(60));
    assertThat(outbox(sent)).isZero();
    assertThat(outbox(waiting)).isEqualTo(2);
  }

  @Test
  void whatWasJustSentStaysWhenTheServiceLivesInAnotherMonth() {
    List<UUID> sent = publish(FACTS, numbered(freshKey(), 3));
    awaitSent(sent, PATIENCE);
    Clock ahead = Clock.offset(Clock.systemUTC(), Duration.ofDays(30));

    new Housekeeping(database, transaction, tenants, ahead, Clock.systemUTC()).tidy();

    assertThat(outbox(sent)).isEqualTo(3);
  }

  @Test
  void expiredAnswersLeave() {
    Instant now = Instant.now();
    String expired = freshKey();
    String valid = freshKey();
    idempotency(expired, now.minusSeconds(1));
    idempotency(valid, now.plusSeconds(3600));

    tidyAt(now);

    assertThat(answers(expired)).isZero();
    assertThat(answers(valid)).isEqualTo(1);
  }

  @Test
  void aKeyThatIsUsedAgainWhileItIsTidiedKeepsItsNewAnswer() {
    Instant now = Instant.now();
    String key = freshKey();
    idempotency(key, now.minusSeconds(1));

    CompletableFuture<Void> tidying =
        effects.inTenant(
            () -> {
              database
                  .sql("update idempotency_record set expires_at = ? where key = ?")
                  .params(Timestamp.from(now.plusSeconds(3600)), key)
                  .update();
              CompletableFuture<Void> running = CompletableFuture.runAsync(() -> tidyAt(now));
              await().atMost(PATIENCE).until(this::somebodyWaitsForARow);
              return running;
            });
    tidying.join();

    assertThat(answers(key)).isEqualTo(1);
  }

  private boolean somebodyWaitsForARow() {
    return count("select count(*) from pg_locks where not granted") > 0;
  }

  @Test
  void moreRowsThanOneChunkLeave() {
    Instant longAgo = Instant.now().minus(Duration.ofDays(70));
    database
        .sql(
            """
            insert into outbox_event (event_id, tenant_id, destination, target, event_key, type,
                                      schema_version, payload, created_at, published_at)
            select gen_random_uuid(), ?, 'kafka', 'many', 'k', 'fact.noted', 1, '{}', ?, ?
              from generate_series(1, 12000)
            """)
        .params(LARKFIELD, Timestamp.from(longAgo), Timestamp.from(longAgo))
        .update();

    tidyAt(Instant.now());

    assertThat(count("select count(*) from outbox_event where target = 'many'")).isZero();
  }

  private void tidyAt(Instant now) {
    Clock then = Clock.fixed(now, ZoneOffset.UTC);
    new Housekeeping(database, transaction, tenants, then, then).tidy();
  }

  private UUID received(Instant sent, Instant received) {
    UUID id = Uuid7.at(sent);
    database
        .sql("insert into inbox_message (consumer, message_id, received_at) values (?, ?, ?)")
        .params("housekeeping", id, Timestamp.from(received))
        .update();
    return id;
  }

  private void idempotency(String key, Instant expiry) {
    effects.inTenant(
        () ->
            database
                .sql(
                    """
                    insert into idempotency_record
                      (tenant_id, principal, key, request_hash, status, headers, body, expires_at)
                    values (?, 'somebody', ?, '\\x00', 201, '{}', '', ?)
                    """)
                .params(LARKFIELD, key, Timestamp.from(expiry))
                .update());
  }

  private long answers(String key) {
    return effects.inTenant(
        () ->
            database
                .sql("select count(*) from idempotency_record where key = ?")
                .param(key)
                .query(Long.class)
                .single());
  }

  private long outbox(List<UUID> events) {
    return database
        .sql("select count(*) from outbox_event where event_id = any(?)")
        .param(events.toArray(UUID[]::new))
        .query(Long.class)
        .single();
  }

  private long inbox(UUID message) {
    return database
        .sql("select count(*) from inbox_message where message_id = ?")
        .param(message)
        .query(Long.class)
        .single();
  }

  private long count(String query) {
    return database.sql(query).query(Long.class).single();
  }
}
