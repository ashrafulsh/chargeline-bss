package dev.chargeline.platform.messaging;

import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.core.Uuid7;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

public final class Outbox {

  private static final int LARGEST_PAYLOAD = 256 * 1024;
  private static final String INSERT =
      """
      insert into outbox_event
        (event_id, tenant_id, destination, target, event_key, type, schema_version, payload, created_at,
         headers)
      values (?, ?, ?, ?, ?, ?, ?, cast(? as jsonb), ?,
        jsonb_strip_nulls(jsonb_build_object('traceparent', cast(? as text))))
      """;

  public record Row(
      UUID id,
      String destination,
      String target,
      String key,
      String type,
      int version,
      Object payload,
      Instant at,
      Map<String, String> headers) {}

  private final JdbcTemplate database;
  private final Clock clock;
  private final Set<EventTopic> topics;
  private final Set<JobQueue> queues;
  private final Traces traces;

  Outbox(
      JdbcTemplate database,
      Clock clock,
      Set<EventTopic> topics,
      Set<JobQueue> queues,
      Traces traces) {
    this.database = database;
    this.clock = clock;
    this.topics = topics;
    this.queues = queues;
    this.traces = traces;
  }

  public List<UUID> publish(EventTopic topic, List<Message> events) {
    requireDeclared(topics.contains(topic), topic.name());
    return write(KafkaBroker.DESTINATION, topic.name(), events);
  }

  public List<UUID> enqueue(JobQueue queue, List<Message> jobs) {
    requireDeclared(queues.contains(queue), queue.name());
    return write(RabbitBroker.DESTINATION, queue.name(), jobs);
  }

  public List<Row> prepared(EventTopic topic, List<Message> events) {
    requireDeclared(topics.contains(topic), topic.name());
    Instant now = clock.instant();
    String trace = traces.current();
    Map<String, String> headers = trace == null ? Map.of() : Map.of("traceparent", trace);
    return events.stream()
        .map(
            event ->
                new Row(
                    Uuid7.at(now),
                    KafkaBroker.DESTINATION,
                    topic.name(),
                    event.key(),
                    event.type(),
                    event.schemaVersion(),
                    event.data(),
                    now,
                    headers))
        .toList();
  }

  private static void requireDeclared(boolean declared, String target) {
    if (!declared) {
      throw new IllegalStateException(target + " is not declared by this service");
    }
  }

  private List<UUID> write(String destination, String target, List<Message> messages) {
    if (!TransactionSynchronizationManager.isActualTransactionActive()) {
      throw new IllegalStateException("a message is written in the transaction of its change");
    }
    UUID tenant = TenantContext.require();
    Instant now = clock.instant();
    String trace = traces.current();
    List<UUID> ids = new ArrayList<>(messages.size());
    List<Object[]> rows = new ArrayList<>(messages.size());
    for (Message message : messages) {
      UUID id = Uuid7.at(now);
      ids.add(id);
      rows.add(
          new Object[] {
            id,
            tenant,
            destination,
            target,
            message.key(),
            message.type(),
            message.schemaVersion(),
            payload(message),
            Timestamp.from(now),
            trace
          });
    }
    database.batchUpdate(INSERT, rows);
    return ids;
  }

  private static String payload(Message message) {
    String payload = Envelope.JSON.writeValueAsString(message.data());
    if (payload.getBytes(StandardCharsets.UTF_8).length > LARGEST_PAYLOAD) {
      throw new IllegalArgumentException(
          "the payload of " + message.type() + " is larger than 256 KiB");
    }
    return payload;
  }
}
