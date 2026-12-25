package dev.chargeline.commerce.application;

import dev.chargeline.commerce.application.OrderRow.Entry;
import dev.chargeline.commerce.application.OrderRow.HoldReason;
import dev.chargeline.commerce.application.OrderRow.Target;
import dev.chargeline.commerce.domain.BillingAccount;
import dev.chargeline.commerce.domain.OrderItem;
import dev.chargeline.commerce.domain.OrderScene.Planned;
import dev.chargeline.commerce.domain.OrderState;
import dev.chargeline.commerce.domain.OrderTask;
import dev.chargeline.commerce.domain.PricePreview;
import dev.chargeline.commerce.domain.SalesChannel;
import dev.chargeline.platform.core.TenantContext;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class OrderTable {

  enum Mode {
    RUNNING,
    WAITING
  }

  record OpenOrder(UUID line, Mode mode, UUID order) {}

  record Filter(OrderState state, UUID account, UUID customer) {}

  record Dated(UUID id, Instant startsAt) {}

  record Stamp(SalesChannel channel, String staff, Instant now) {}

  static final String OPEN =
      "('ACKNOWLEDGED', 'HELD', 'IN_PROGRESS', 'ASSESSING_CANCELLATION', 'PENDING_CANCELLATION')";

  private static final UUID AFTER_ALL = new UUID(-1, -1);
  private static final int MOST_OPEN_ITEMS = 1000;

  private static final String WISH =
      """
      jsonb_build_object(
        'id', i.id, 'action', i.action, 'offerId', i.offering_version_id,
        'lineId', i.subscription_id, 'start', i.change_when, 'on', i.change_on,
        'parts', jsonb_build_object(
          'numberId', i.msisdn_id, 'simId', i.sim_card_id, 'accessRef', i.access_ref))
      """;

  private static final String ORDER =
      """
      select jsonb_build_object(
        'id', r.id, 'version', r.row_version, 'number', r.number,
        'accountId', r.billing_account_id, 'customerId', r.customer_id, 'channel', r.channel,
        'staff', r.created_by,
        'state', r.state, 'holdReason', r.hold_reason, 'price', r.price_preview,
        'createdAt', r.created_at, 'submittedAt', r.submitted_at, 'completedAt', r.completed_at,
        'items', (
          select coalesce(jsonb_agg(jsonb_build_object(
                   'wish', %s, 'state', i.state, 'target', i.target_state,
                   'startsAt', i.starts_at,
                   'number', m.number, 'iccid', c.iccid,
                   'line', coalesce(lm.number, l.access_ref),
                   'offer', case when v.id is not null then jsonb_build_object(
                     'versionId', v.id, 'code', o.code, 'kind', o.kind, 'name', v.name,
                     'requiresCodes', to_jsonb(v.requires_codes)) end)
                   order by i.line_no), '[]')
            from product_order_item i
            left join msisdn m on m.tenant_id = i.tenant_id and m.id = i.msisdn_id
            left join sim_card c on c.tenant_id = i.tenant_id and c.id = i.sim_card_id
            left join subscription l on l.tenant_id = i.tenant_id and l.id = i.subscription_id
            left join msisdn lm on lm.tenant_id = l.tenant_id and lm.id = l.msisdn_id
            left join offering_version v
              on v.tenant_id = i.tenant_id and v.id = i.offering_version_id
            left join product_offering o on o.tenant_id = v.tenant_id and o.id = v.offering_id
           where i.tenant_id = r.tenant_id and i.order_id = r.id),
        'tasks', (
          select coalesce(jsonb_agg(jsonb_build_object(
                   'startedAt', t.started_at, 'finishedAt', t.finished_at,
                   'notBefore', t.not_before, 'attempts', t.attempts,
                   'lastError', t.last_error, 'undo', t.undo_state,
                   'task', jsonb_build_object(
                     'id', t.id, 'itemId', t.item_id, 'kind', t.kind, 'state', t.state,
                     'dependsOn', to_jsonb(t.depends_on)))
                   order by t.place), '[]')
            from order_task t
           where t.tenant_id = r.tenant_id and t.order_id = r.id))
        from product_order r
       where r.id = ?
      """
          .formatted(WISH);

  private final JdbcClient database;

  OrderTable(JdbcClient database) {
    this.database = database;
  }

  Optional<OrderRow> order(UUID id) {
    return database
        .sql(ORDER)
        .param(id)
        .query(String.class)
        .optional()
        .map(json -> OfferTable.JSON.readValue(json, OrderRow.class));
  }

  Optional<OrderRow> orderToChange(UUID id) {
    return database
        .sql("select id from product_order where id = ? for no key update")
        .param(id)
        .query(UUID.class)
        .optional()
        .flatMap(this::order);
  }

  List<Entry> page(Filter filter, UUID after, int size) {
    return database
        .sql(
            """
            select r.id, r.number, r.state, r.hold_reason, a.number as account,
                   c.display_name as customer, a.currency,
                   (select count(*) from product_order_item i
                     where i.tenant_id = r.tenant_id and i.order_id = r.id) as size,
                   cast(r.price_preview #>> '{monthly,gross}' as numeric) as monthly,
                   r.created_at, r.submitted_at
              from product_order r
              join billing_account a on a.tenant_id = r.tenant_id and a.id = r.billing_account_id
              join customer c on c.tenant_id = r.tenant_id and c.id = r.customer_id
             where r.id < :after %s %s %s
             order by r.id desc
             limit :size
            """
                .formatted(
                    filter.state() == null ? "" : "and r.state = :state",
                    filter.account() == null ? "" : "and r.billing_account_id = :account",
                    filter.customer() == null ? "" : "and r.customer_id = :customer"))
        .param("after", after == null ? AFTER_ALL : after)
        .param("state", filter.state() == null ? null : filter.state().name())
        .param("account", filter.account())
        .param("customer", filter.customer())
        .param("size", size)
        .query(
            (row, number) ->
                new Entry(
                    row.getObject("id", UUID.class),
                    row.getString("number"),
                    OrderState.valueOf(row.getString("state")),
                    row.getString("hold_reason") == null
                        ? null
                        : HoldReason.valueOf(row.getString("hold_reason")),
                    row.getString("account"),
                    row.getString("customer"),
                    row.getString("currency"),
                    row.getInt("size"),
                    row.getBigDecimal("monthly"),
                    row.getTimestamp("created_at").toInstant(),
                    row.getTimestamp("submitted_at") == null
                        ? null
                        : row.getTimestamp("submitted_at").toInstant()))
        .list();
  }

  void insert(UUID id, BillingAccount account, SalesChannel channel, String staff, Instant now) {
    database
        .sql(
            """
            insert into product_order
              (id, tenant_id, customer_id, billing_account_id, channel, created_by, created_at,
               changed_at)
            values (?, ?, ?, ?, ?, ?, ?, ?)
            """)
        .params(
            id,
            TenantContext.require(),
            account.customerId(),
            account.id(),
            channel.name(),
            staff,
            Timestamp.from(now),
            Timestamp.from(now))
        .update();
  }

  void replaceItems(UUID order, List<OrderItem> items, Instant now) {
    database.sql("delete from product_order_item where order_id = ?").param(order).update();
    insertItems(order, items, null);
    database
        .sql(
            """
            update product_order
               set row_version = row_version + 1, price_preview = null, changed_at = ?
             where id = ?
            """)
        .params(Timestamp.from(now), order)
        .update();
  }

  private void insertItems(UUID order, List<OrderItem> items, Target target) {
    if (items.isEmpty()) {
      return;
    }
    database
        .sql(
            """
            insert into product_order_item
              (id, tenant_id, order_id, line_no, action, target_state, offering_version_id,
               subscription_id, msisdn_id, sim_card_id, access_ref, change_when, change_on)
            select id, :tenant, :order, place, action, cast(:target as jsonb), "offerId", "lineId",
                   cast(parts ->> 'numberId' as uuid), cast(parts ->> 'simId' as uuid),
                   parts ->> 'accessRef', start, "on"
              from rows from (
                     jsonb_to_recordset(cast(:items as jsonb)) as (
                       id uuid, action text, "offerId" uuid, "lineId" uuid, parts jsonb, start text,
                       "on" date)
                   ) with ordinality
                     as item (id, action, "offerId", "lineId", parts, start, "on", place)
            """)
        .param("tenant", TenantContext.require())
        .param("order", order)
        .param("target", target == null ? null : OfferTable.JSON.writeValueAsString(target))
        .param("items", OfferTable.JSON.writeValueAsString(items))
        .update();
  }

  void savePrice(UUID order, PricePreview price, Instant now) {
    database
        .sql(
            """
            update product_order
               set row_version = row_version + 1, price_preview = cast(? as jsonb), changed_at = ?
             where id = ?
            """)
        .params(OfferTable.JSON.writeValueAsString(price), Timestamp.from(now), order)
        .update();
  }

  List<OpenOrder> openOrdersOf(Collection<UUID> lines) {
    return database
        .sql(
            """
            select subscription_id as line, mode, order_id as "order"
              from open_line_order
             where subscription_id = any (
                     array(select cast(jsonb_array_elements_text(cast(? as jsonb)) as uuid)))
             order by mode
            """)
        .param(OfferTable.JSON.writeValueAsString(lines))
        .query(OpenOrder.class)
        .list();
  }

  List<LineView.Order> openOrdersOf(UUID line) {
    return database
        .sql(
            """
            select r.id, r.number, l.mode = 'WAITING' as waiting
              from open_line_order l
              join product_order r on r.tenant_id = l.tenant_id and r.id = l.order_id
             where l.subscription_id = ?
             order by l.mode
             limit 2
            """)
        .param(line)
        .query(LineView.Order.class)
        .list();
  }

  List<Planned> planned(UUID account) {
    return database
        .sql(
            """
            select jsonb_build_object('item', %s, 'at', coalesce(i.starts_at, r.submitted_at))
              from product_order r
              join product_order_item i on i.tenant_id = r.tenant_id and i.order_id = r.id
             where r.billing_account_id = ? and r.state in %s
               and i.state = 'OPEN' and i.action in ('MODIFY', 'DELETE')
             order by i.id
             limit ?
            """
                .formatted(WISH, OPEN))
        .params(account, MOST_OPEN_ITEMS)
        .query(String.class)
        .list()
        .stream()
        .map(json -> OfferTable.JSON.readValue(json, Planned.class))
        .toList();
  }

  Set<UUID> known(UUID account, Collection<UUID> offers, Collection<UUID> lines) {
    return database
        .sql(
            """
            select id from offering_version
             where id = any (array(select cast(jsonb_array_elements_text(cast(:offers as jsonb)) as uuid)))
               and state <> 'DRAFT'
            union all
            select id from subscription
             where id = any (array(select cast(jsonb_array_elements_text(cast(:lines as jsonb)) as uuid)))
               and billing_account_id = :account
             limit 100
            """)
        .param("offers", OfferTable.JSON.writeValueAsString(offers))
        .param("lines", OfferTable.JSON.writeValueAsString(lines))
        .param("account", account)
        .query(UUID.class)
        .set();
  }

  Set<String> takenAccesses(Collection<String> wanted) {
    database
        .sql("select pg_advisory_xact_lock(hashtextextended(?, 0))")
        .param(TenantContext.require() + " accesses")
        .query(row -> {});
    return database
        .sql(
            """
            with wanted as (
              select jsonb_array_elements_text(cast(:wanted as jsonb)) as access)
            select s.access_ref from wanted
              join subscription s on s.access_ref = wanted.access
               and s.state not in ('TERMINATED', 'CANCELLED')
            union
            select i.access_ref from wanted
              join product_order_item i on i.access_ref = wanted.access and i.state = 'OPEN'
             limit 50
            """)
        .param("wanted", OfferTable.JSON.writeValueAsString(wanted))
        .query(String.class)
        .set();
  }

  BigDecimal openAmount(UUID account) {
    return database
        .sql("select open_amount from account_receivable_view where billing_account_id = ?")
        .param(account)
        .query(BigDecimal.class)
        .optional()
        .orElse(BigDecimal.ZERO);
  }

  void accept(
      UUID order,
      OrderState state,
      HoldReason hold,
      PricePreview price,
      List<OpenOrder> lines,
      List<Dated> dates,
      Instant now) {
    database
        .sql(
            """
            with opened as (
              update product_order_item i set state = 'OPEN', starts_at = d."startsAt"
                from jsonb_to_recordset(cast(:dates as jsonb)) as d (id uuid, "startsAt" timestamptz)
               where i.id = d.id
            )
            insert into open_line_order (tenant_id, subscription_id, mode, order_id)
            select :tenant, line, mode, :order
              from jsonb_to_recordset(cast(:lines as jsonb)) as l (line uuid, mode text)
            """)
        .param("dates", OfferTable.JSON.writeValueAsString(dates))
        .param("lines", OfferTable.JSON.writeValueAsString(lines))
        .param("tenant", TenantContext.require())
        .param("order", order)
        .update();
    database
        .sql(
            """
            update product_order
               set row_version = row_version + 1, state = :state, hold_reason = :hold,
                   price_preview = cast(:price as jsonb), number = :number, submitted_at = :now, changed_at = :now
             where id = :order
            """)
        .param("state", state.name())
        .param("hold", hold == null ? null : hold.name())
        .param("price", OfferTable.JSON.writeValueAsString(price))
        .param("number", nextNumber())
        .param("now", Timestamp.from(now))
        .param("order", order)
        .update();
  }

  void release(UUID order, Instant now) {
    database
        .sql(
            """
            update product_order
               set row_version = row_version + 1, state = 'ACKNOWLEDGED', hold_reason = null,
                   changed_at = ?
             where id = ?
            """)
        .params(Timestamp.from(now), order)
        .update();
  }

  void insertStateOrder(UUID order, LineRow line, OrderItem item, Target target, Stamp stamp) {
    database
        .sql(
            """
            insert into product_order
              (id, tenant_id, number, customer_id, billing_account_id, channel, state, created_by,
               created_at, changed_at, submitted_at)
            values (:id, :tenant, :number, :customer, :account, :channel, 'ACKNOWLEDGED', :staff,
                    :now, :now, :now)
            """)
        .param("id", order)
        .param("tenant", TenantContext.require())
        .param("number", nextNumber())
        .param("customer", line.line().customerId())
        .param("account", line.line().accountId())
        .param("channel", stamp.channel().name())
        .param("staff", stamp.staff())
        .param("now", Timestamp.from(stamp.now()))
        .update();
    insertItems(order, List.of(item), target);
    database
        .sql("update product_order_item set state = 'OPEN', starts_at = ? where id = ?")
        .params(Timestamp.from(stamp.now()), item.id())
        .update();
  }

  void insertTasks(UUID order, List<OrderTask> tasks, List<Dated> later, Instant now) {
    database
        .sql(
            """
            insert into order_task
              (id, tenant_id, order_id, item_id, place, kind, state, depends_on, started_at,
               finished_at, not_before)
            select task.id, :tenant, :order, "itemId", place, kind,
                   case when state = 'READY' and later.id is not null then 'PENDING' else state end,
                   array(select cast(jsonb_array_elements_text("dependsOn") as uuid)),
                   case when state = 'DONE' then cast(:now as timestamptz) end,
                   case when state = 'DONE' then cast(:now as timestamptz) end,
                   case when place = min(place) over (partition by "itemId")
                        then later."startsAt" end
              from rows from (
                     jsonb_to_recordset(cast(:tasks as jsonb)) as (
                       id uuid, "itemId" uuid, kind text, state text, "dependsOn" jsonb)
                   ) with ordinality as task (id, "itemId", kind, state, "dependsOn", place)
              left join jsonb_to_recordset(cast(:later as jsonb)) as later (
                     id uuid, "startsAt" timestamptz)
                on later.id = "itemId"
            """)
        .param("later", OfferTable.JSON.writeValueAsString(later))
        .param("tenant", TenantContext.require())
        .param("order", order)
        .param("tasks", OfferTable.JSON.writeValueAsString(tasks))
        .param("now", Timestamp.from(now))
        .update();
  }

  int deleteDraftsBefore(Instant moment) {
    return database
        .sql("delete from product_order where state = 'DRAFT' and changed_at < ?")
        .param(Timestamp.from(moment))
        .update();
  }

  void lockTheNumbers() {
    database
        .sql(
            """
            insert into account_series as s (tenant_id, prefix, next_no)
            select t.id, t.number_prefix || '-O', 1 from tenant t where t.id = ?
            on conflict (tenant_id, prefix) do update set next_no = s.next_no
            """)
        .param(TenantContext.require())
        .update();
  }

  private String nextNumber() {
    return database
        .sql(
            """
            with series as (
              insert into account_series as s (tenant_id, prefix, next_no)
              select t.id, t.number_prefix || '-O', 2 from tenant t where t.id = ?
              on conflict (tenant_id, prefix) do update set next_no = s.next_no + 1
              returning s.prefix, s.next_no - 1 as no
            )
            select prefix || lpad(no::text, greatest(5, length(no::text)), '0') from series
            """)
        .param(TenantContext.require())
        .query(String.class)
        .single();
  }
}
