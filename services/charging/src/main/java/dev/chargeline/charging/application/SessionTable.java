package dev.chargeline.charging.application;

import dev.chargeline.charging.domain.Bucket;
import dev.chargeline.charging.domain.Match;
import dev.chargeline.charging.domain.SessionOutcome.Unfunded;
import dev.chargeline.charging.domain.SessionOutcome.Work;
import dev.chargeline.charging.domain.SessionScene;
import dev.chargeline.charging.domain.SessionScene.Earlier;
import dev.chargeline.charging.domain.SessionScene.Held;
import dev.chargeline.charging.domain.SessionScene.Operation;
import dev.chargeline.charging.domain.SessionScene.Place;
import dev.chargeline.charging.domain.SessionScene.ServedLine;
import dev.chargeline.charging.domain.SessionScene.Session;
import dev.chargeline.charging.domain.UsageRecord;
import dev.chargeline.charging.domain.UsageReport;
import dev.chargeline.charging.domain.UsageReport.Identity;
import dev.chargeline.charging.domain.UsageReport.Kind;
import dev.chargeline.platform.messaging.Outbox;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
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
      List<Match> matches,
      List<Match> candidates,
      List<Earlier> earlier,
      boolean chargingIdUsed) {

    SessionScene scene() {
      return new SessionScene(
          account.account(),
          openSessions,
          line,
          session,
          operation,
          buckets,
          held,
          known,
          matches,
          candidates,
          earlier,
          chargingIdUsed);
    }
  }

  private record Asked(
      String kind,
      boolean record,
      UUID session,
      UUID line,
      String subscriber,
      String access,
      boolean alsoEnded,
      long sequence,
      List<Integer> groups,
      List<Place> containers,
      String chargingId,
      Instant from,
      Instant to,
      Identity identity) {}

  private static final String WIRELINE = "gli-";

  private final JdbcClient database;

  SessionTable(JdbcClient database) {
    this.database = database;
  }

  Optional<SessionScene> scene(UsageReport report, Identity identity, Instant now) {
    String subscriber = report.subscriber();
    boolean isWireline = subscriber != null && subscriber.startsWith(WIRELINE);
    List<Place> containers =
        report.groups().stream()
            .flatMap(
                group -> group.used().stream().map(one -> new Place(group.code(), one.sequence())))
            .toList();
    return scene(
        new Asked(
            report.kind().name(),
            false,
            report.session(),
            null,
            isWireline ? null : subscriber,
            isWireline ? subscriber.substring(WIRELINE.length()) : null,
            report.kind() == Kind.UPDATE || report.kind() == Kind.RELEASE,
            report.sequence(),
            report.groups().stream().map(UsageReport.Group::code).toList(),
            containers,
            report.chargingId(),
            report.earliest(),
            report.latest(),
            identity),
        now);
  }

  Optional<SessionScene> scene(UsageRecord record, Instant now) {
    return scene(
        new Asked(
            record.kind().name(),
            true,
            null,
            record.line(),
            null,
            null,
            false,
            0,
            List.of(record.ratingGroup()),
            List.of(),
            record.chargingId(),
            record.start(),
            record.end(),
            null),
        now);
  }

  private Optional<SessionScene> scene(Asked asked, Instant now) {
    Found found =
        Json.MAPPER.readValue(
            database
                .sql("select session_scene(cast(? as jsonb), cast(? as timestamptz))::text")
                .param(Json.text(asked))
                .param(now.toString())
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
