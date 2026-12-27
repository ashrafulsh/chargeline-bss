package dev.chargeline.commerce.application;

import dev.chargeline.commerce.domain.ContactKind;
import dev.chargeline.commerce.domain.MessageChannel;
import dev.chargeline.platform.core.TenantContext;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;

@Component
class NotificationTable {

  record Place(
      UUID id,
      UUID customerId,
      ZoneId zone,
      Set<ContactKind> contacts,
      Map<LocalDate, Integer> days) {}

  record Scene(String operator, List<Place> places, Set<String> known) {}

  record Planned(
      UUID id,
      UUID accountId,
      UUID customerId,
      String type,
      MessageChannel channel,
      String dedupeKey,
      UUID templateId,
      int templateVersion,
      Map<String, String> params,
      String preview,
      String state,
      String reason,
      LocalDate localDay,
      boolean counts,
      Instant dueAt,
      Instant sendAfter) {}

  record Waiting(
      UUID id,
      String type,
      MessageChannel channel,
      int attempts,
      Instant dueAt,
      ZoneId zone,
      boolean urgent,
      String subject,
      String body,
      Map<String, String> params,
      String customer,
      String operator,
      CustomerRow.Contact contact) {}

  record Due(UUID id, String type) {}

  record Outcome(
      Notifications.State state,
      String reason,
      int attempts,
      Instant sendAfter,
      Instant sentAt,
      String reference) {}

  private static final TypeReference<Map<String, String>> VALUES = new TypeReference<>() {};
  private static final UUID AFTER_ALL = new UUID(-1, -1);

  private final JdbcClient database;

  NotificationTable(JdbcClient database) {
    this.database = database;
  }

  void lock(Collection<UUID> accounts) {
    database
        .sql("select id from billing_account where id = any(?) order by id for no key update")
        .param(accounts.toArray(UUID[]::new))
        .query(UUID.class)
        .list();
  }

  Scene scene(Collection<UUID> accounts, Collection<String> keys, LocalDate firstDay) {
    return OfferTable.JSON.readValue(
        database
            .sql(
                """
                select jsonb_build_object(
                  'operator', (select t.name from tenant t where t.id = :tenant),
                  'known', (
                    select coalesce(jsonb_agg(n.dedupe_key), '[]') from notification n
                     where n.tenant_id = :tenant and n.dedupe_key = any (:keys)),
                  'places', (
                    select coalesce(jsonb_agg(jsonb_build_object(
                             'id', a.id, 'customerId', a.customer_id, 'zone', a.zone,
                             'contacts', (
                               select coalesce(jsonb_agg(k.kind), '[]') from contact_point k
                                where k.tenant_id = a.tenant_id and k.customer_id = a.customer_id
                                  and k.is_primary and k.value_enc is not null),
                             'days', (
                               select coalesce(jsonb_object_agg(d.local_day, d.size), '{}')
                                 from (select n.local_day, count(*) as size
                                         from notification n
                                        where n.tenant_id = a.tenant_id and n.account_id = a.id
                                          and n.counts and n.local_day >= :firstDay
                                        group by n.local_day) d))), '[]')
                      from billing_account a where a.id = any (:accounts)))
                """)
            .param("tenant", TenantContext.require())
            .param("keys", keys.toArray(String[]::new))
            .param("firstDay", firstDay)
            .param("accounts", accounts.toArray(UUID[]::new))
            .query(String.class)
            .single(),
        Scene.class);
  }

  Set<UUID> insert(List<Planned> planned, Instant now) {
    return Set.copyOf(
        database
            .sql(
                """
                with added as (
                  insert into notification
                    (id, tenant_id, account_id, customer_id, type, channel, dedupe_key, template_id,
                     template_version, params, body_preview, state, reason, local_day, counts, created_at,
                     due_at, send_after)
                  select n.id, ?, n."accountId", n."customerId", n.type, n.channel, n."dedupeKey",
                         n."templateId", n."templateVersion", n.params, n.preview, n.state, n.reason,
                         n."localDay", n.counts, ?, n."dueAt", n."sendAfter"
                    from jsonb_to_recordset(cast(? as jsonb)) as n (
                           id uuid, "accountId" uuid, "customerId" uuid, type text, channel text,
                           "dedupeKey" text, "templateId" uuid, "templateVersion" int, params jsonb,
                           preview text, state text, reason text, "localDay" date, counts boolean,
                           "dueAt" timestamptz, "sendAfter" timestamptz)
                  on conflict (tenant_id, dedupe_key) do nothing
                  returning id
                )
                select id from added limit ?
                """)
            .params(
                TenantContext.require(),
                Timestamp.from(now),
                OfferTable.JSON.writeValueAsString(planned),
                planned.size())
            .query(UUID.class)
            .list());
  }

  List<Due> queueDue(Instant now, Instant lookAgain, int size) {
    return database
        .sql(
            """
            with due as (
              select id from notification
               where state in ('PLANNED', 'QUEUED') and send_after <= :now
               order by send_after
               limit :size
               for update skip locked
            )
            update notification n set state = 'QUEUED', send_after = :again
              from due where n.id = due.id
            returning n.id, n.type
            """)
        .param("now", Timestamp.from(now))
        .param("again", Timestamp.from(lookAgain))
        .param("size", size)
        .query(Due.class)
        .list();
  }

  Optional<Waiting> waiting(UUID id) {
    return database
        .sql(
            """
            select n.id, n.type, n.channel, n.attempts, n.due_at, a.zone, t.urgent, t.subject, t.body,
                   n.params, c.display_name, o.name as operator, k.id as contact_id, k.kind,
                   k.value_enc, k.verified_at
              from notification n
              join billing_account a on a.tenant_id = n.tenant_id and a.id = n.account_id
              join customer c on c.tenant_id = a.tenant_id and c.id = a.customer_id
              join notification_template t on t.tenant_id = n.tenant_id and t.id = n.template_id
                                          and t.version = n.template_version
              join tenant o on o.id = n.tenant_id
              left join contact_point k on k.tenant_id = c.tenant_id and k.customer_id = c.id
                                       and k.is_primary and k.value_enc is not null
                                       and k.kind = case n.channel when 'SMS' then 'PHONE' else 'EMAIL' end
             where n.id = ? and n.state = 'QUEUED'
            """)
        .param(id)
        .query(NotificationTable::waiting)
        .optional();
  }

  boolean save(UUID id, Outcome outcome) {
    return database
            .sql(
                """
                update notification n
                   set state = :state, reason = :reason, attempts = :attempts,
                       send_after = coalesce(cast(:sendAfter as timestamptz), send_after),
                       sent_at = cast(:sentAt as timestamptz), provider_ref = :reference,
                       counts = counts and :state in ('PLANNED', 'SENT'),
                       local_day = coalesce(
                         (select cast(cast(:sendAfter as timestamptz) at time zone a.zone as date)
                            from billing_account a
                           where a.tenant_id = n.tenant_id and a.id = n.account_id
                             and cast(:sendAfter as timestamptz) is not null), local_day)
                 where id = :id and state = 'QUEUED'
                """)
            .param("state", outcome.state().name())
            .param("reason", outcome.reason())
            .param("attempts", outcome.attempts())
            .param("sendAfter", stamp(outcome.sendAfter()))
            .param("sentAt", stamp(outcome.sentAt()))
            .param("reference", outcome.reference())
            .param("id", id)
            .update()
        == 1;
  }

  List<Notifications.Entry> page(UUID account, UUID before, int size) {
    return database
        .sql(
            """
            select id, type, channel, state, reason, body_preview, attempts, template_version,
                   created_at, send_after, sent_at
              from notification
             where account_id = ? and id < ?
             order by id desc
             limit ?
            """)
        .params(account, before == null ? AFTER_ALL : before, size)
        .query(NotificationTable::entry)
        .list();
  }

  private static Timestamp stamp(Instant at) {
    return at == null ? null : Timestamp.from(at);
  }

  private static Instant moment(ResultSet row, String column) throws SQLException {
    Timestamp at = row.getTimestamp(column);
    return at == null ? null : at.toInstant();
  }

  private static Waiting waiting(ResultSet row, int number) throws SQLException {
    UUID contact = row.getObject("contact_id", UUID.class);
    return new Waiting(
        row.getObject("id", UUID.class),
        row.getString("type"),
        MessageChannel.valueOf(row.getString("channel")),
        row.getInt("attempts"),
        moment(row, "due_at"),
        ZoneId.of(row.getString("zone")),
        row.getBoolean("urgent"),
        row.getString("subject"),
        row.getString("body"),
        OfferTable.JSON.readValue(row.getString("params"), VALUES),
        row.getString("display_name"),
        row.getString("operator"),
        contact == null
            ? null
            : new CustomerRow.Contact(
                contact,
                ContactKind.valueOf(row.getString("kind")),
                row.getBytes("value_enc"),
                true,
                moment(row, "verified_at")));
  }

  private static Notifications.Entry entry(ResultSet row, int number) throws SQLException {
    return new Notifications.Entry(
        row.getObject("id", UUID.class),
        row.getString("type"),
        MessageChannel.valueOf(row.getString("channel")),
        Notifications.State.valueOf(row.getString("state")),
        row.getString("reason"),
        row.getString("body_preview"),
        row.getInt("attempts"),
        row.getInt("template_version"),
        moment(row, "created_at"),
        moment(row, "send_after"),
        moment(row, "sent_at"));
  }
}
