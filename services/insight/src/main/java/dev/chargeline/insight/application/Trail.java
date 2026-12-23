package dev.chargeline.insight.application;

import dev.chargeline.insight.domain.Recorded;
import dev.chargeline.insight.domain.Search;
import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.messaging.Audit;
import dev.chargeline.platform.messaging.Change;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@Transactional
public class Trail {

  public record Place(Instant at, UUID id) {

    public static Place of(Recorded entry) {
      return new Place(entry.at(), entry.id());
    }
  }

  private static final String DAY =
      "at time zone (select zone from tenant where id = current_setting('app.tenant_id')::uuid)";

  private final JdbcClient database;
  private final Audit audit;

  Trail(JdbcClient database, Audit audit) {
    this.database = database;
    this.audit = audit;
  }

  public List<Recorded> search(Search search, Place after, int limit) {
    List<Recorded> entries = rows(Rows.WITHOUT_VALUES, search, after, limit);
    if (after == null) {
      looked("audit.search", search);
    }
    return entries;
  }

  public List<Recorded> export(Search search, Place after, int limit) {
    List<Recorded> entries = rows(Rows.WITH_VALUES, search, after, limit);
    if (after == null) {
      looked("audit.export", search);
    }
    return entries;
  }

  public Optional<Recorded> read(UUID id) {
    Optional<Recorded> entry =
        database
            .sql(
                "select "
                    + Rows.WITH_VALUES
                    + " from audit_archive where tenant_id = ? and id = ? limit 1")
            .params(TenantContext.require(), id)
            .query(Rows::recorded)
            .optional();
    if (entry.isPresent()) {
      audit.record(Change.of("audit.read", "audit-entry", id.toString()));
    }
    return entry;
  }

  private void looked(String action, Search search) {
    audit.record(Change.of(action, "audit", "trail").to(search.fields()));
  }

  private List<Recorded> rows(String columns, Search search, Place after, int limit) {
    List<String> conditions = new ArrayList<>(List.of("tenant_id = ?"));
    List<Object> values = new ArrayList<>(List.of(TenantContext.require()));
    where("subject_id = ?", search.subjectId(), conditions, values);
    where("subject_type = ?", search.subjectType(), conditions, values);
    where("actor_id = ?", search.actor(), conditions, values);
    where("action = ?", search.action(), conditions, values);
    where("at >= cast(? as date)::timestamp " + DAY, search.from(), conditions, values);
    where("at < (cast(? as date) + 1)::timestamp " + DAY, search.to(), conditions, values);
    if (after != null) {
      conditions.add("(at, id) < (?, ?)");
      values.add(OffsetDateTime.ofInstant(after.at(), ZoneOffset.UTC));
      values.add(after.id());
    }
    values.add(limit);
    return database
        .sql(
            "select "
                + columns
                + " from audit_archive where "
                + String.join(" and ", conditions)
                + " order by at desc, id desc limit ?")
        .params(values)
        .query(Rows::recorded)
        .list();
  }

  private static void where(
      String condition, Object value, List<String> conditions, List<Object> values) {
    if (value != null) {
      conditions.add(condition);
      values.add(value);
    }
  }
}
