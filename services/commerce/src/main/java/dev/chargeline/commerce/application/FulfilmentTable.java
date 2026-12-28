package dev.chargeline.commerce.application;

import dev.chargeline.commerce.application.OrderRow.ItemState;
import dev.chargeline.commerce.domain.Barred;
import dev.chargeline.commerce.domain.OrderState;
import dev.chargeline.commerce.domain.TaskWork;
import dev.chargeline.platform.core.TenantContext;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;

@Component
class FulfilmentTable {

  record Place(UUID order, UUID account, UUID item, UUID line, OrderState state) {}

  record Heard(long sentSeq, long netSeq, Barred netBarred) {}

  private static final int AT_ONCE = 100;
  private static final TypeReference<List<TaskWork>> TASKS = new TypeReference<>() {};
  private static final String TASK =
      """
      jsonb_build_object(
        'task', jsonb_build_object(
          'id', t.id, 'itemId', t.item_id, 'kind', t.kind, 'state', t.state,
          'dependsOn', to_jsonb(t.depends_on)),
        'attempts', t.attempts, 'failures', t.failures, 'lastError', t.last_error,
        'notBefore', t.not_before, 'startedAt', t.started_at, 'finishedAt', t.finished_at,
        'forward', jsonb_build_object(
          'no', t.try_no, 'state', t.command_state, 'command', t.command),
        'undo', jsonb_build_object(
          'no', t.undo_no, 'state', t.undo_state, 'command', t.undo_command),
        'tries', t.tries)
      """;

  private final JdbcClient database;

  FulfilmentTable(JdbcClient database) {
    this.database = database;
  }

  List<UUID> ordersWithWork(Instant now) {
    return database
        .sql(
            """
            select r.id
              from order_task t
              join product_order r on r.tenant_id = t.tenant_id and r.id = t.order_id
             where t.state = 'READY' and r.state in ('ACKNOWLEDGED', 'IN_PROGRESS')
               and (t.not_before is null or t.not_before <= :now)
             group by r.id, r.submitted_at
             order by r.submitted_at
             limit :size
            """)
        .param("now", Timestamp.from(now))
        .param("size", AT_ONCE)
        .query(UUID.class)
        .list();
  }

  List<UUID> ordersToAskAgain(Instant now) {
    return database
        .sql(
            """
            select distinct t.order_id
              from order_task t
             where t.not_before <= ? and (t.state = 'RUNNING' or t.undo_state = 'OPEN')
             limit ?
            """)
        .params(Timestamp.from(now), AT_ONCE)
        .query(UUID.class)
        .list();
  }

  List<UUID> ordersWhoseDayHasCome(UUID after, Instant now) {
    return database
        .sql(
            """
            select distinct r.id
              from order_task t
              join product_order r on r.tenant_id = t.tenant_id and r.id = t.order_id
             where t.state = 'PENDING' and t.not_before <= :now and r.id > :after
               and r.state in ('ACKNOWLEDGED', 'IN_PROGRESS')
             order by r.id
             limit :size
            """)
        .param("now", Timestamp.from(now))
        .param("after", after)
        .param("size", AT_ONCE)
        .query(UUID.class)
        .list();
  }

  Optional<UUID> accountOf(UUID order) {
    return database
        .sql("select billing_account_id from product_order where id = ?")
        .param(order)
        .query(UUID.class)
        .optional();
  }

  boolean lockUnlessInWork(UUID order) {
    return database
        .sql("select id from product_order where id = ? for no key update skip locked")
        .param(order)
        .query(UUID.class)
        .optional()
        .isPresent();
  }

  Optional<Place> place(UUID task) {
    return database
        .sql(
            """
            select r.id as "order", r.billing_account_id as account, i.id as item,
                   i.subscription_id as line, r.state
              from order_task t
              join product_order r on r.tenant_id = t.tenant_id and r.id = t.order_id
              join product_order_item i on i.tenant_id = t.tenant_id and i.id = t.item_id
             where t.id = ?
            """)
        .param(task)
        .query(Place.class)
        .optional();
  }

  List<TaskWork> tasks(UUID order) {
    return OfferTable.JSON.readValue(
        database
            .sql(
                "select coalesce(jsonb_agg("
                    + TASK
                    + " order by t.place), '[]') from order_task t where t.order_id = ?")
            .param(order)
            .query(String.class)
            .single(),
        TASKS);
  }

  TaskWork task(UUID id) {
    return OfferTable.JSON.readValue(
        database
            .sql("select " + TASK + " from order_task t where t.id = ?")
            .param(id)
            .query(String.class)
            .single(),
        TaskWork.class);
  }

  void save(Collection<TaskWork> tasks) {
    if (tasks.isEmpty()) {
      return;
    }
    database
        .sql(
            """
            update order_task t
               set state = n.task ->> 'state', attempts = n.attempts, failures = n.failures,
                   last_error = n."lastError", not_before = n."notBefore",
                   started_at = n."startedAt", finished_at = n."finishedAt",
                   try_no = cast(n.forward ->> 'no' as int),
                   command_state = n.forward ->> 'state',
                   command = n.forward -> 'command',
                   undo_no = cast(n.undo ->> 'no' as int),
                   undo_state = n.undo ->> 'state',
                   undo_command = n.undo -> 'command',
                   tries = n.tries
              from (select cast(l.task ->> 'id' as uuid) as id, l.*
                      from jsonb_to_recordset(cast(? as jsonb)) as l (
                             task jsonb, attempts int, failures int, "lastError" text,
                             "notBefore" timestamptz, "startedAt" timestamptz,
                             "finishedAt" timestamptz, forward jsonb, undo jsonb, tries jsonb)
                    offset 0) n
             where t.id = n.id
            """)
        .param(OfferTable.JSON.writeValueAsString(tasks))
        .update();
  }

  void saveOrder(UUID order, OrderState state, Instant completed, Instant now) {
    database
        .sql(
            """
            update product_order
               set row_version = row_version + 1, state = :state, hold_reason = null,
                   completed_at = :completed, changed_at = :now
             where id = :order
            """)
        .param("state", state.name())
        .param("completed", completed == null ? null : Timestamp.from(completed))
        .param("now", Timestamp.from(now))
        .param("order", order)
        .update();
  }

  void saveItem(UUID item, ItemState state) {
    database
        .sql(
            """
            with ended as (
              update product_order_item set state = :state where id = :item
              returning tenant_id, order_id, subscription_id
            )
            delete from open_line_order l
             using ended e
             where l.tenant_id = e.tenant_id and l.order_id = e.order_id
               and l.subscription_id = e.subscription_id
               and not exists (
                     select 1 from product_order_item other
                      where other.tenant_id = e.tenant_id and other.order_id = e.order_id
                        and other.subscription_id = e.subscription_id
                        and other.state = 'OPEN' and other.id <> :item)
            """)
        .param("state", state.name())
        .param("item", item)
        .update();
  }

  void saveLine(UUID item, UUID line) {
    database
        .sql("update product_order_item set subscription_id = ? where id = ?")
        .params(line, item)
        .update();
  }

  void takeTheLine(UUID order, UUID line) {
    database
        .sql(
            """
            insert into open_line_order (tenant_id, subscription_id, mode, order_id)
            values (:tenant, :line, 'RUNNING', :order)
            on conflict do nothing
            """)
        .param("tenant", TenantContext.require())
        .param("line", line)
        .param("order", order)
        .update();
    database
        .sql(
            """
            delete from open_line_order
             where subscription_id = ? and order_id = ? and mode = 'WAITING'
            """)
        .params(line, order)
        .update();
  }

  Heard heard(UUID line) {
    return database
        .sql("select sent_seq, net_seq, net_barred from subscription where id = ?")
        .param(line)
        .query(Heard.class)
        .single();
  }

  long nextSeq(UUID line, Barred barred) {
    return database
        .sql(
            """
            update subscription set sent_seq = sent_seq + 1, sent_barred = ?
             where id = ?
            returning sent_seq
            """)
        .params(barred.name(), line)
        .query(Long.class)
        .single();
  }

  void confirm(UUID line, long seq, Barred barred) {
    database
        .sql(
            """
            update subscription set net_seq = :seq, net_barred = :barred
             where id = :line and net_seq < :seq
            """)
        .param("seq", seq)
        .param("barred", barred.name())
        .param("line", line)
        .update();
  }

  void changeNumber(UUID item, UUID line, UUID number) {
    change("msisdn_id", item, line, number);
  }

  void changeSim(UUID item, UUID line, UUID sim) {
    change("sim_card_id", item, line, sim);
  }

  private void change(String column, UUID item, UUID line, UUID wanted) {
    database
        .sql(
            """
            with line as (
              update subscription set %1$s = :wanted where id = :line
            )
            update product_order_item set %1$s = :wanted where id = :item
            """
                .formatted(column))
        .param("wanted", wanted)
        .param("line", line)
        .param("item", item)
        .update();
  }
}
