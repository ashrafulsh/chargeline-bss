package dev.chargeline.commerce.application;

import dev.chargeline.commerce.domain.CustomerSegment;
import dev.chargeline.commerce.domain.FalloutCode;
import dev.chargeline.commerce.domain.FalloutState;
import dev.chargeline.commerce.domain.Repair;
import dev.chargeline.commerce.domain.TaskKind;
import dev.chargeline.platform.core.TenantContext;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class FalloutTable {

  record Filter(FalloutState state, FalloutCode code, String assignee) {}

  record Solution(Repair repair, String reason, String reference) {}

  private static final UUID BEFORE_ALL = new UUID(0, 0);
  private static final int MOST_CASES = 1000;
  private static final String CASES =
      """
      select f.id, f.row_version, f.order_id, r.number as order_number, f.task_id, t.item_id, t.kind,
             f.code, f.compensation, f.state, f.assignee, f.due_at, f.repair, f.repair_reason,
             f.reference, f.opened_at, f.resolved_at, c.display_name as customer, a.segment,
             coalesce(m.number, lm.number, i.access_ref, l.access_ref) as line,
             coalesce(m.id, lm.id) is not null as has_a_number, t.attempts,
             t.last_error
        from fallout_case f
        join product_order r on r.tenant_id = f.tenant_id and r.id = f.order_id
        join customer c on c.tenant_id = r.tenant_id and c.id = r.customer_id
        join billing_account a on a.tenant_id = r.tenant_id and a.id = r.billing_account_id
        join order_task t on t.tenant_id = f.tenant_id and t.id = f.task_id
        join product_order_item i on i.tenant_id = t.tenant_id and i.id = t.item_id
        left join msisdn m on m.tenant_id = i.tenant_id and m.id = i.msisdn_id
        left join subscription l on l.tenant_id = i.tenant_id and l.id = i.subscription_id
        left join msisdn lm on lm.tenant_id = l.tenant_id and lm.id = l.msisdn_id
      """;

  private final JdbcClient database;

  FalloutTable(JdbcClient database) {
    this.database = database;
  }

  List<CaseRow> page(Filter filter, UUID after, int size) {
    return database
        .sql(
            CASES
                + """
                 where (f.due_at, f.id) > (
                         select coalesce(max(last.due_at), '-infinity'), cast(:after as uuid)
                           from fallout_case last where last.id = :after)
                   %s %s %s
                 order by f.due_at, f.id
                 limit :size
                """
                    .formatted(
                        filter.state() == null
                            ? "and f.state <> 'RESOLVED'"
                            : "and f.state = :state",
                        filter.code() == null ? "" : "and f.code = :code",
                        filter.assignee() == null ? "" : "and f.assignee = :assignee"))
        .param("after", after == null ? BEFORE_ALL : after)
        .param("state", filter.state() == null ? null : filter.state().name())
        .param("code", filter.code() == null ? null : filter.code().code())
        .param("assignee", filter.assignee())
        .param("size", size)
        .query(FalloutTable::row)
        .list();
  }

  Optional<CaseRow> one(UUID id) {
    return database.sql(CASES + " where f.id = ?").param(id).query(FalloutTable::row).optional();
  }

  List<CaseRow> ofOrder(UUID order) {
    return database
        .sql(CASES + " where f.order_id = ? order by f.id desc limit ?")
        .params(order, MOST_CASES)
        .query(FalloutTable::row)
        .list();
  }

  boolean open(
      UUID id,
      UUID order,
      UUID task,
      FalloutCode code,
      boolean compensation,
      Instant due,
      Instant now) {
    return database
            .sql(
                """
                insert into fallout_case
                  (id, tenant_id, order_id, task_id, code, compensation, due_at, opened_at)
                values (?, ?, ?, ?, ?, ?, ?, ?)
                on conflict (tenant_id, task_id) where state <> 'RESOLVED' do nothing
                """)
            .params(
                id,
                TenantContext.require(),
                order,
                task,
                code.code(),
                compensation,
                Timestamp.from(due),
                Timestamp.from(now))
            .update()
        == 1;
  }

  List<UUID> close(Collection<UUID> tasks, Solution solution, Instant now) {
    return database
        .sql(
            """
            update fallout_case
               set state = 'RESOLVED', repair = :repair, repair_reason = :reason,
                   reference = :reference, resolved_at = :now, row_version = row_version + 1
             where state <> 'RESOLVED'
               and task_id = any (
                     array(select cast(jsonb_array_elements_text(cast(:tasks as jsonb)) as uuid)))
            returning id
            """)
        .param("repair", solution.repair().name())
        .param("reason", solution.reason())
        .param("reference", solution.reference())
        .param("now", Timestamp.from(now))
        .param("tasks", OfferTable.JSON.writeValueAsString(tasks))
        .query(UUID.class)
        .list();
  }

  boolean assign(UUID id, String assignee) {
    return database
            .sql(
                """
                update fallout_case
                   set state = 'ASSIGNED', assignee = ?, row_version = row_version + 1
                 where id = ? and state <> 'RESOLVED'
                """)
            .params(assignee, id)
            .update()
        == 1;
  }

  Map<String, Long> openByCode() {
    return database
        .sql(
            """
            select code, count(*) as size from fallout_case
             where state <> 'RESOLVED'
             group by code
             limit 20
            """)
        .query((row, number) -> Map.entry(row.getString("code"), row.getLong("size")))
        .list()
        .stream()
        .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
  }

  long overdue(Instant now) {
    return database
        .sql("select count(*) from fallout_case where state <> 'RESOLVED' and due_at < ?")
        .param(Timestamp.from(now))
        .query(Long.class)
        .single();
  }

  private static CaseRow row(ResultSet row, int number) throws SQLException {
    return new CaseRow(
        row.getObject("id", UUID.class),
        row.getLong("row_version"),
        row.getObject("order_id", UUID.class),
        row.getString("order_number"),
        row.getObject("task_id", UUID.class),
        row.getObject("item_id", UUID.class),
        TaskKind.valueOf(row.getString("kind")),
        FalloutCode.of(row.getString("code")),
        row.getBoolean("compensation"),
        FalloutState.valueOf(row.getString("state")),
        row.getString("assignee"),
        row.getTimestamp("due_at").toInstant(),
        row.getString("repair") == null ? null : Repair.valueOf(row.getString("repair")),
        row.getString("repair_reason"),
        row.getString("reference"),
        row.getTimestamp("opened_at").toInstant(),
        row.getTimestamp("resolved_at") == null
            ? null
            : row.getTimestamp("resolved_at").toInstant(),
        row.getString("customer"),
        CustomerSegment.valueOf(row.getString("segment")),
        row.getString("line"),
        row.getBoolean("has_a_number"),
        row.getInt("attempts"),
        row.getString("last_error"));
  }
}
