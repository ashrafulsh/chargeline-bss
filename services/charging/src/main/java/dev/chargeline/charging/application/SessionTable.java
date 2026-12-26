package dev.chargeline.charging.application;

import dev.chargeline.charging.domain.Bucket;
import dev.chargeline.charging.domain.SessionOutcome.Unfunded;
import dev.chargeline.charging.domain.SessionOutcome.Work;
import dev.chargeline.charging.domain.SessionScene;
import dev.chargeline.charging.domain.SessionScene.Held;
import dev.chargeline.charging.domain.SessionScene.Match;
import dev.chargeline.charging.domain.SessionScene.Operation;
import dev.chargeline.charging.domain.SessionScene.Place;
import dev.chargeline.charging.domain.SessionScene.ServedLine;
import dev.chargeline.charging.domain.SessionScene.Session;
import dev.chargeline.charging.domain.UsageReport;
import dev.chargeline.charging.domain.UsageReport.Kind;
import dev.chargeline.platform.messaging.Outbox;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.node.ObjectNode;

@Component
class SessionTable {

  private record Found(
      AccountRow account,
      int openSessions,
      ServedLine line,
      Session session,
      Operation operation,
      List<Bucket> buckets,
      List<Held> held,
      Set<Place> known,
      List<Match> matches) {

    SessionScene scene() {
      return new SessionScene(
          account.account(), openSessions, line, session, operation, buckets, held, known, matches);
    }
  }

  private static final String WIRELINE = "gli-";

  private final JdbcClient database;

  SessionTable(JdbcClient database) {
    this.database = database;
  }

  Optional<SessionScene> scene(UsageReport report, Instant now) {
    String subscriber = report.subscriber();
    boolean isWireline = subscriber != null && subscriber.startsWith(WIRELINE);
    List<Place> containers =
        report.groups().stream()
            .flatMap(
                group -> group.used().stream().map(one -> new Place(group.code(), one.sequence())))
            .toList();
    Instant earliest = report.earliest();
    Found found =
        Json.MAPPER.readValue(
            database
                .sql(
                    """
                    select session_scene(cast(:session as uuid), cast(:subscriber as text),
                             cast(:access as text), :alsoEnded, :sequence, :groups,
                             cast(:containers as jsonb), :since, :now)::text
                    """)
                .param("session", report.session())
                .param("subscriber", isWireline ? null : subscriber)
                .param("access", isWireline ? subscriber.substring(WIRELINE.length()) : null)
                .param("alsoEnded", report.kind() != Kind.CREATE)
                .param("sequence", report.sequence())
                .param(
                    "groups",
                    report.groups().stream().map(UsageReport.Group::code).toArray(Integer[]::new))
                .param("containers", Json.text(containers))
                .param("since", Timestamp.from(earliest.isBefore(now) ? earliest : now))
                .param("now", Timestamp.from(now))
                .query(String.class)
                .single(),
            Found.class);
    return Optional.ofNullable(found.account()).map(account -> found.scene());
  }

  void write(Work work, List<Outbox.Row> events) {
    ObjectNode outcome = Json.MAPPER.valueToTree(work);
    outcome.set("events", Json.MAPPER.valueToTree(events));
    database
        .sql("select session_write(cast(? as jsonb))::text")
        .param(Json.text(outcome))
        .query((row, number) -> number)
        .single();
  }

  void keep(List<Unfunded> unfunded) {
    database
        .sql("select record_unfunded(cast(? as jsonb))::text")
        .param(Json.text(unfunded))
        .query((row, number) -> number)
        .single();
  }
}
