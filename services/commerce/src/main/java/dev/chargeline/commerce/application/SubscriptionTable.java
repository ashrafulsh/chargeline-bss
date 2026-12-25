package dev.chargeline.commerce.application;

import dev.chargeline.commerce.domain.Barred;
import dev.chargeline.commerce.domain.LineItem;
import dev.chargeline.commerce.domain.LineStep;
import dev.chargeline.commerce.domain.Subscription;
import dev.chargeline.platform.core.TenantContext;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class SubscriptionTable {

  static final int MOST_LINES = 1000;

  private static final UUID BEFORE_ALL = new UUID(0, 0);
  private static final int NEWEST_STEPS = 100;
  private static final int DUE_AT_ONCE = 100;
  private static final Duration ITEMS_KEPT = Duration.ofDays(400);

  private static final String LINES =
      """
      select jsonb_build_object(
        'line', jsonb_build_object(
          'id', s.id, 'accountId', s.billing_account_id, 'customerId', s.customer_id,
          'version', s.row_version, 'state', s.state, 'reasons', to_jsonb(s.suspension_reasons),
          'restriction', s.restriction, 'activatedAt', s.activated_at,
          'terminateAt', s.terminate_at, 'terminatedAt', s.terminated_at,
          'items', (
            select coalesce(jsonb_agg(jsonb_build_object(
                     'id', i.id, 'role', i.role, 'from', i.from_at, 'to', i.to_at,
                     'offer', jsonb_build_object(
                       'versionId', v.id, 'code', o.code, 'kind', o.kind, 'name', v.name,
                       'requiresCodes', to_jsonb(v.requires_codes)))
                     order by i.from_at, i.id), '[]')
              from subscription_item i
              join offering_version v on v.tenant_id = i.tenant_id and v.id = i.offering_version_id
              join product_offering o on o.tenant_id = v.tenant_id and o.id = v.offering_id
             where i.tenant_id = s.tenant_id and i.subscription_id = s.id
               and (i.to_at is null or i.to_at > :since or i.to_at = s.terminated_at))),
        'barred', s.net_barred,
        'resources', jsonb_build_object(
          'numberId', s.msisdn_id, 'number', m.number, 'simId', s.sim_card_id, 'iccid', c.iccid,
          'supi', c.supi, 'accessRef', s.access_ref))
        from subscription s
        left join msisdn m on m.tenant_id = s.tenant_id and m.id = s.msisdn_id
        left join sim_card c on c.tenant_id = s.tenant_id and c.id = s.sim_card_id
      """;

  private final JdbcClient database;

  SubscriptionTable(JdbcClient database) {
    this.database = database;
  }

  Optional<LineRow> line(UUID id, Instant now) {
    return lines(" where s.id = :id", Map.of("id", id), 1, now).stream().findFirst();
  }

  Optional<LineRow> lineToChange(UUID id, Instant now) {
    return database
        .sql("select id from subscription where id = ? for no key update")
        .param(id)
        .query(UUID.class)
        .optional()
        .flatMap(found -> line(found, now));
  }

  void lock(Collection<UUID> lines) {
    database
        .sql(
            """
            select id from subscription
             where id = any (
                     array(select cast(jsonb_array_elements_text(cast(? as jsonb)) as uuid)))
             order by id
               for no key update
            """)
        .param(OfferTable.JSON.writeValueAsString(lines))
        .query(row -> {});
  }

  void confirm(UUID line, Barred barred) {
    database
        .sql(
            """
            update subscription
               set sent_seq = sent_seq + 1, sent_barred = :barred,
                   net_seq = sent_seq + 1, net_barred = :barred
             where id = :line
            """)
        .param("barred", barred.name())
        .param("line", line)
        .update();
  }

  List<LineRow> page(UUID account, UUID after, int size, Instant now) {
    return lines(
        " where s.billing_account_id = :account and s.id > :after",
        Map.of("account", account, "after", after == null ? BEFORE_ALL : after),
        size,
        now);
  }

  List<LineRow> notOver(UUID account, Instant now) {
    return lines(
        " where s.billing_account_id = :account and s.state not in ('TERMINATED', 'CANCELLED')",
        Map.of("account", account),
        MOST_LINES + 1,
        now);
  }

  List<LineRow> everActive(UUID after, int size, Instant now) {
    return lines(
        " where s.activated_at is not null and s.id > :after",
        Map.of("after", after == null ? BEFORE_ALL : after),
        size,
        now);
  }

  private List<LineRow> lines(String which, Map<String, ?> values, int size, Instant now) {
    return database
        .sql(LINES + which + " order by s.id limit :size")
        .param("since", Timestamp.from(now.minus(ITEMS_KEPT)))
        .param("size", size)
        .params(values)
        .query(String.class)
        .list()
        .stream()
        .map(json -> OfferTable.JSON.readValue(json, LineRow.class))
        .toList();
  }

  List<LineView.Step> history(UUID id) {
    return database
        .sql(
            """
            select version, from_state as "from", to_state as "to", action, reason, actor, at
              from subscription_status_history
             where subscription_id = ?
             order by version desc
             limit ?
            """)
        .params(id, NEWEST_STEPS)
        .query(LineView.Step.class)
        .list();
  }

  List<UUID> due(UUID after, Instant now) {
    return database
        .sql(
            """
            select id from subscription
             where state = 'PENDING_TERMINATE' and terminate_at <= ? and id > ?
             order by id
             limit ?
            """)
        .params(Timestamp.from(now), after, DUE_AT_ONCE)
        .query(UUID.class)
        .list();
  }

  boolean insert(LineRow row, String actor, Instant now) {
    Subscription line = row.line();
    boolean added =
        database
                .sql(
                    """
                    insert into subscription
                      (id, tenant_id, row_version, billing_account_id, customer_id, state, msisdn_id,
                       sim_card_id, access_ref, created_at)
                    values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    on conflict do nothing
                    """)
                .params(
                    line.id(),
                    TenantContext.require(),
                    line.version(),
                    line.accountId(),
                    line.customerId(),
                    line.state().name(),
                    row.resources().numberId(),
                    row.resources().simId(),
                    row.resources().accessRef(),
                    Timestamp.from(now))
                .update()
            == 1;
    if (added) {
      database
          .sql(
              """
              insert into subscription_status_history
                (tenant_id, subscription_id, version, to_state, action, actor, at)
              values (?, ?, ?, ?, 'CREATE', ?, ?)
              """)
          .params(
              TenantContext.require(),
              line.id(),
              line.version(),
              line.state().name(),
              actor,
              Timestamp.from(now))
          .update();
      saveItems(List.of(), line);
    }
    return added;
  }

  void save(List<LineStep> steps, String actor, Instant now) {
    Subscription before = steps.getFirst().before();
    Subscription after = steps.getLast().after();
    database
        .sql(
            """
            with moved as (
              update subscription
                 set row_version = :version, state = :state,
                     suspension_reasons =
                       array(select jsonb_array_elements_text(cast(:reasons as jsonb))),
                     restriction = :restriction, activated_at = :activatedAt,
                     terminate_at = :terminateAt, terminated_at = :terminatedAt
               where id = :id
            )
            insert into subscription_status_history
              (tenant_id, subscription_id, version, from_state, to_state, action, reason, actor, at)
            select :tenant, :id, version, "from", "to", action, reason, :actor, :now
              from jsonb_to_recordset(cast(:steps as jsonb)) as step (
                     version bigint, "from" text, "to" text, action text, reason text)
            """)
        .param("tenant", TenantContext.require())
        .param("id", after.id())
        .param("version", after.version())
        .param("state", after.state().name())
        .param("reasons", OfferTable.JSON.writeValueAsString(after.reasons()))
        .param("restriction", after.restriction().name())
        .param("activatedAt", time(after.activatedAt()))
        .param("terminateAt", time(after.terminateAt()))
        .param("terminatedAt", time(after.terminatedAt()))
        .param("steps", OfferTable.JSON.writeValueAsString(steps.stream().map(this::told).toList()))
        .param("actor", actor)
        .param("now", Timestamp.from(now))
        .update();
    if (!before.items().equals(after.items())) {
      saveItems(before.items(), after);
    }
  }

  private LineView.Step told(LineStep step) {
    return new LineView.Step(
        step.after().version(),
        step.before().state(),
        step.after().state(),
        step.action().name(),
        step.reason(),
        null,
        null);
  }

  private void saveItems(List<LineItem> before, Subscription after) {
    Set<UUID> left = after.items().stream().map(LineItem::id).collect(Collectors.toSet());
    List<UUID> gone = before.stream().map(LineItem::id).filter(id -> !left.contains(id)).toList();
    List<LineItem> changed =
        Stream.concat(
                after.items().stream().filter(item -> !before.contains(item)),
                before.stream().filter(item -> gone.contains(item.id())))
            .toList();
    database
        .sql(
            """
            merge into subscription_item i
            using (
              select id, role, cast(offer ->> 'versionId' as uuid) as version_id, "from", "to",
                     cast(:gone as jsonb) @> to_jsonb(id) as gone
                from jsonb_to_recordset(cast(:items as jsonb)) as item (
                       id uuid, role text, offer jsonb, "from" timestamptz, "to" timestamptz)) n
               on i.id = n.id
             when matched and n.gone then delete
             when matched then update set from_at = n."from", to_at = n."to"
             when not matched then insert
               (id, tenant_id, subscription_id, offering_version_id, role, from_at, to_at)
               values (n.id, :tenant, :line, n.version_id, n.role, n."from", n."to")
            """)
        .param("gone", OfferTable.JSON.writeValueAsString(gone))
        .param("items", OfferTable.JSON.writeValueAsString(changed))
        .param("tenant", TenantContext.require())
        .param("line", after.id())
        .update();
  }

  private static Timestamp time(Instant moment) {
    return moment == null ? null : Timestamp.from(moment);
  }
}
