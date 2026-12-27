package dev.chargeline.charging.application;

import dev.chargeline.charging.domain.SessionScene.State;
import dev.chargeline.platform.messaging.Message;
import dev.chargeline.platform.messaging.Outbox;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Component
class SessionEnds {

  record Due(UUID id, Timestamp expiresAt) {}

  private final JdbcClient database;
  private final Outbox outbox;

  SessionEnds(JdbcClient database, Outbox outbox) {
    this.database = database;
    this.outbox = outbox;
  }

  List<Due> due(Instant now, Due after, int most) {
    return database
        .sql(
            """
            select id, expires_at
              from charging_session
             where state = 'OPEN' and expires_at <= ? and (expires_at, id) > (?, ?)
             order by expires_at, id
             limit ?
            """)
        .params(
            Timestamp.from(now),
            after == null ? Timestamp.from(Instant.EPOCH) : after.expiresAt(),
            after == null ? new UUID(0, 0) : after.id(),
            most)
        .query(Due.class)
        .list();
  }

  boolean expire(UUID session, Instant now) {
    Optional<JsonNode> ended = end(session, now);
    ended.ifPresent(
        facts ->
            outbox.publish(
                Periods.TOPIC,
                List.of(
                    new Message(facts.get("accountId").asString(), "session.expired", 1, facts))));
    return ended.isPresent();
  }

  void abort(Map<UUID, String> reasons, Instant now) {
    database
        .sql(
            """
            select session_end(one.id, ?, one.reason, ?)::text
              from unnest(?, ?) as one (id, reason)
            """)
        .params(
            State.ABORTED.name(),
            Timestamp.from(now),
            reasons.keySet().toArray(UUID[]::new),
            reasons.values().toArray(String[]::new))
        .query(String.class)
        .list();
  }

  private Optional<JsonNode> end(UUID session, Instant now) {
    return database
        .sql("select session_end(?, ?, null, ?)::text")
        .params(session, State.EXPIRED.name(), Timestamp.from(now))
        .query((row, number) -> Optional.ofNullable(row.getString(1)))
        .single()
        .map(Json.MAPPER::readTree)
        .map(SessionEnds::withoutNulls);
  }

  private static JsonNode withoutNulls(JsonNode facts) {
    ((tools.jackson.databind.node.ObjectNode) facts).removeNulls();
    return facts;
  }
}
