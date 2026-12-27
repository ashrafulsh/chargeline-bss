package dev.chargeline.commerce.application;

import dev.chargeline.commerce.domain.MessageChannel;
import dev.chargeline.platform.core.TenantContext;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class TemplateTable {

  private static final int MOST = 500;
  private static final String ACTIVE =
      """
      select id, version, type, channel, language, subject, body, urgent, no_daily_limit, created_at
        from notification_template
       where state = 'ACTIVE'
      """;

  private final JdbcClient database;

  TemplateTable(JdbcClient database) {
    this.database = database;
  }

  List<Templates.Template> active() {
    return database
        .sql(ACTIVE + " order by type, channel, language limit ?")
        .param(MOST)
        .query(TemplateTable::row)
        .list();
  }

  Optional<Templates.Template> one(UUID id) {
    return database.sql(ACTIVE + " and id = ?").param(id).query(TemplateTable::row).optional();
  }

  Optional<Templates.Template> oneToChange(UUID id) {
    return database
        .sql(ACTIVE + " and id = ? for no key update")
        .param(id)
        .query(TemplateTable::row)
        .optional();
  }

  void retire(UUID id) {
    database
        .sql("update notification_template set state = 'OLD' where id = ? and state = 'ACTIVE'")
        .param(id)
        .update();
  }

  int insert(List<Templates.Template> templates, Instant now) {
    return database
        .sql(
            """
            insert into notification_template
              (id, tenant_id, version, type, channel, language, subject, body, urgent, no_daily_limit,
               created_at)
            select t.id, ?, t.version, t.type, t.channel, t.language, t.subject, t.body, t.urgent,
                   t."noDailyLimit", ?
              from jsonb_to_recordset(cast(? as jsonb)) as t (
                     id uuid, version int, type text, channel text, language text, subject text,
                     body text, urgent boolean, "noDailyLimit" boolean)
             order by t.type, t.channel, t.language
            on conflict do nothing
            """)
        .params(
            TenantContext.require(),
            Timestamp.from(now),
            OfferTable.JSON.writeValueAsString(templates))
        .update();
  }

  private static Templates.Template row(ResultSet row, int number) throws SQLException {
    return new Templates.Template(
        row.getObject("id", UUID.class),
        row.getInt("version"),
        row.getString("type"),
        MessageChannel.valueOf(row.getString("channel")),
        row.getString("language"),
        row.getString("subject"),
        row.getString("body"),
        row.getBoolean("urgent"),
        row.getBoolean("no_daily_limit"),
        row.getTimestamp("created_at").toInstant());
  }
}
