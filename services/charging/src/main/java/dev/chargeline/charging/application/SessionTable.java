package dev.chargeline.charging.application;

import dev.chargeline.charging.domain.Bucket;
import dev.chargeline.charging.domain.CapPolicy;
import dev.chargeline.charging.domain.Charge;
import dev.chargeline.charging.domain.Match;
import dev.chargeline.charging.domain.RecordTurn.Booked;
import dev.chargeline.charging.domain.Rerating.Affected;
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
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.node.ArrayNode;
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
      List<CapPolicy> policies,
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
          policies,
          held,
          known,
          matches,
          candidates,
          earlier,
          chargingIdUsed);
    }
  }

  record Scenes(List<SessionScene> scenes, Set<String> booked) {}

  private record FoundRecords(List<Found> scenes, Set<String> booked) {}

  private record Asked(
      String key,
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
            null,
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

  Scenes scenes(List<UsageRecord> records, Instant now) {
    FoundRecords found =
        Json.MAPPER.readValue(
            database
                .sql("select record_scenes(cast(? as jsonb), cast(? as timestamptz))::text")
                .param(Json.text(records.stream().map(SessionTable::asked).toList()))
                .param(now.toString())
                .query(String.class)
                .single(),
            FoundRecords.class);
    for (int number = 0; number < records.size(); number++) {
      if (found.scenes().get(number).account() == null) {
        throw new IllegalStateException(
            "line " + records.get(number).line() + " is not known here yet");
      }
    }
    return new Scenes(found.scenes().stream().map(Found::scene).toList(), found.booked());
  }

  private static Asked asked(UsageRecord record) {
    return new Asked(
        record.key(),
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
        null);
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

  void write(Work work, List<Outbox.Row> events, List<Outbox.Row> ofUnfunded) {
    database
        .sql("select session_write(cast(? as jsonb))::text")
        .param(Json.text(outcome(work, events, ofUnfunded)))
        .query((row, number) -> number)
        .single();
  }

  long write(List<ObjectNode> works, List<Booked> records) {
    return database
        .sql("select record_write(cast(? as jsonb), cast(? as jsonb))")
        .param(Json.text(works))
        .param(Json.text(records))
        .query(Long.class)
        .single();
  }

  void rerate(List<ObjectNode> works) {
    database
        .sql("select rerating_write(cast(? as jsonb))::text")
        .param(Json.text(works))
        .query((row, number) -> number)
        .single();
  }

  List<Affected> affected(List<UUID> matches) {
    return List.of(
        Json.MAPPER.readValue(
            database
                .sql("select rerating_scene(?)::text")
                .param(matches.toArray(UUID[]::new))
                .query(String.class)
                .single(),
            Affected[].class));
  }

  List<SessionScene> scenesOf(List<Affected> rows, Instant now) {
    String found =
        database
            .sql("select record_scenes(cast(? as jsonb), cast(? as timestamptz))::text")
            .param(Json.text(rows.stream().map(SessionTable::asked).toList()))
            .param(now.toString())
            .query(String.class)
            .single();
    return Json.MAPPER.readValue(found, FoundRecords.class).scenes().stream()
        .map(Found::scene)
        .toList();
  }

  private static Asked asked(Affected row) {
    return new Asked(
        null,
        Match.Kind.SESSION.name(),
        true,
        null,
        row.line(),
        null,
        null,
        false,
        0,
        List.of(row.match().ratingGroup()),
        List.of(),
        null,
        row.charges().stream().map(Charge::eventStart).min(Comparator.naturalOrder()).orElseThrow(),
        row.charges().getLast().eventEnd(),
        null);
  }

  static ObjectNode outcome(Work work, List<Outbox.Row> events, List<Outbox.Row> ofUnfunded) {
    ObjectNode outcome = Json.MAPPER.valueToTree(work);
    outcome.remove("crossings");
    outcome.set("unfunded", withEvents(work.unfunded(), ofUnfunded));
    outcome.set("events", Json.MAPPER.valueToTree(events));
    return outcome;
  }

  List<UUID> keep(List<Unfunded> unfunded, List<Outbox.Row> events) {
    return List.of(
        Json.MAPPER.readValue(
            database
                .sql("select to_jsonb(record_unfunded(cast(? as jsonb)))::text")
                .param(Json.text(withEvents(unfunded, events)))
                .query(String.class)
                .single(),
            UUID[].class));
  }

  List<String> cross(List<UsageBook.Crossed> crossings) {
    return List.of(
        Json.MAPPER.readValue(
            database
                .sql("select to_jsonb(record_crossings(cast(? as jsonb)))::text")
                .param(Json.text(crossings))
                .query(String.class)
                .single(),
            String[].class));
  }

  private static ArrayNode withEvents(List<Unfunded> unfunded, List<Outbox.Row> events) {
    ArrayNode rows = Json.MAPPER.createArrayNode();
    for (int number = 0; number < unfunded.size(); number++) {
      ObjectNode row = Json.MAPPER.valueToTree(unfunded.get(number));
      rows.add(row.set("event", Json.MAPPER.valueToTree(events.get(number))));
    }
    return rows;
  }
}
