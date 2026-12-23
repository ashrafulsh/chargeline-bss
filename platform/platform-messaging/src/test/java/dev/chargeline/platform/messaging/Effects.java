package dev.chargeline.platform.messaging;

import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.test.TestIdentity;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
class Effects {

  record Data(int number, int failures) {}

  private final JdbcTemplate database;
  private final TransactionTemplate transaction;
  private final Map<UUID, List<Instant>> refusals = new ConcurrentHashMap<>();

  Effects(JdbcTemplate database, TransactionTemplate transaction) {
    this.database = database;
    this.transaction = transaction;
  }

  void record(String consumer, List<Envelope> messages) {
    database.batchUpdate(
        "insert into probe_effect (tenant_id, consumer, message_id, event_key, number)"
            + " values (?, ?, ?, ?, ?)",
        messages.stream()
            .map(
                message ->
                    new Object[] {
                      TenantContext.require(),
                      consumer,
                      message.id(),
                      message.key(),
                      message.as(Data.class).number()
                    })
            .toList());
  }

  void refuseThePoisoned(Envelope message) {
    List<Instant> before =
        refusals.computeIfAbsent(message.id(), id -> new CopyOnWriteArrayList<>());
    if (before.size() < message.as(Data.class).failures()) {
      before.add(Instant.now());
      throw new IllegalStateException("poisoned on purpose");
    }
    before.add(Instant.now());
  }

  void keepNewest(List<Envelope> events) {
    database.batchUpdate(
        "insert into probe_view (tenant_id, event_key, version) values (?, ?, ?)"
            + " on conflict (tenant_id, event_key) do update set version = excluded.version"
            + " where probe_view.version < excluded.version",
        events.stream()
            .map(
                event ->
                    new Object[] {
                      TenantContext.require(), event.key(), event.as(Data.class).number()
                    })
            .toList());
  }

  List<Integer> newest(String key) {
    return inTenant(
        () ->
            database.queryForList(
                "select version from probe_view where event_key = ?", Integer.class, key));
  }

  List<Instant> tries(UUID message) {
    return refusals.getOrDefault(message, List.of());
  }

  List<Integer> numbers(String consumer, String key) {
    return inTenant(
        () ->
            database.queryForList(
                "select number from probe_effect where consumer = ? and event_key = ? order by id",
                Integer.class,
                consumer,
                key));
  }

  static List<Message> numbered(String key, int count) {
    return IntStream.range(0, count).mapToObj(number -> message(key, number, 0)).toList();
  }

  static Message message(String key, int number, int failures) {
    return new Message(key, "fact.noted", 1, new Data(number, failures));
  }

  <T> T inTenant(Supplier<T> work) {
    return TenantContext.call(
        TestIdentity.LARKFIELD, () -> transaction.execute(status -> work.get()));
  }
}
