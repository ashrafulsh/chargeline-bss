package dev.chargeline.insight.application;

import dev.chargeline.insight.domain.Recorded;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

public final class Rows {

  static final JsonMapper JSON =
      JsonMapper.builder().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();

  static final String WITHOUT_VALUES =
      """
      service, tenant_id, seq, id, actor_id, actor_kind, role, action, subject_type, subject_id,
      reason, host(source_ip) as source_ip, trace_id, at, encode(prev_hash, 'hex') as prev_hash,
      encode(hash, 'hex') as hash, null as before, null as after
      """;
  static final String WITH_VALUES =
      WITHOUT_VALUES.replace("null as before, null as after", "before, after");

  private Rows() {}

  public static Recorded recorded(ResultSet row, int number) throws SQLException {
    return new Recorded(
        row.getString("service"),
        row.getObject("tenant_id", UUID.class),
        row.getLong("seq"),
        row.getObject("id", UUID.class),
        row.getString("actor_id"),
        row.getString("actor_kind"),
        row.getString("role"),
        row.getString("action"),
        row.getString("subject_type"),
        row.getString("subject_id"),
        row.getString("reason"),
        row.getString("source_ip"),
        row.getString("trace_id"),
        values(row.getString("before")),
        values(row.getString("after")),
        row.getObject("at", OffsetDateTime.class).toInstant(),
        row.getString("prev_hash"),
        row.getString("hash"));
  }

  private static Map<String, Object> values(String json) {
    return json == null ? null : JSON.readValue(json, new TypeReference<>() {});
  }
}
