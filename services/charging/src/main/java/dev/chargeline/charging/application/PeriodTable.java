package dev.chargeline.charging.application;

import dev.chargeline.charging.domain.Arrangement.KnownPeriod;
import dev.chargeline.charging.domain.Arrangement.PeriodKey;
import dev.chargeline.charging.domain.Arrangement.State;
import dev.chargeline.charging.domain.Line;
import dev.chargeline.platform.core.TenantContext;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;

@Component
class PeriodTable {

  record Due(UUID id, Instant renewAt) {}

  private record DueRow(UUID id, Timestamp renewAt) {}

  private static final TypeReference<Map<UUID, String>> NAMES = new TypeReference<>() {};

  private final JdbcClient database;

  PeriodTable(JdbcClient database) {
    this.database = database;
  }

  List<Due> due(Instant now, Due after, int most) {
    return database
        .sql(
            """
            select id, renew_at
              from charging_account
             where renew_at <= ? and (renew_at, id) > (?, ?)
             order by renew_at, id
             limit ?
            """)
        .params(
            Timestamp.from(now),
            Timestamp.from(after == null ? Instant.EPOCH : after.renewAt()),
            after == null ? new UUID(0, 0) : after.id(),
            most)
        .query(DueRow.class)
        .list()
        .stream()
        .map(row -> new Due(row.id(), row.renewAt().toInstant()))
        .toList();
  }

  List<Line> lines(UUID account) {
    return List.of(
        Json.MAPPER.readValue(
            database
                .sql(
                    """
                    select coalesce(
                             jsonb_agg(jsonb_build_object('id', id, 'items', items) order by id), '[]')
                      from charged_subscription
                     where account_id = ?
                    """)
                .param(account)
                .query(String.class)
                .single(),
            Line[].class));
  }

  Map<UUID, String> names(UUID account) {
    return Json.MAPPER.readValue(
        database
            .sql(
                """
                select coalesce(jsonb_object_agg(id, coalesce(msisdn, access_ref)), '{}')
                  from charged_subscription
                 where account_id = ?
                """)
            .param(account)
            .query(String.class)
            .single(),
        NAMES);
  }

  Optional<UUID> accountOf(UUID line) {
    return database
        .sql("select account_id from charged_subscription where id = ?")
        .param(line)
        .query(UUID.class)
        .optional();
  }

  List<KnownPeriod> periods(List<Line> lines, LocalDate from) {
    return database
        .sql(
            """
            select subscription_id, item_ref, period_start, period_end, state
              from allowance_period
             where subscription_id = any(?) and period_start >= ?
            """)
        .params(lines.stream().map(Line::id).toArray(UUID[]::new), from)
        .query(
            (row, number) ->
                new KnownPeriod(
                    new PeriodKey(
                        row.getObject("subscription_id", UUID.class),
                        row.getObject("item_ref", UUID.class),
                        row.getObject("period_start", LocalDate.class)),
                    row.getObject("period_end", LocalDate.class),
                    State.valueOf(row.getString("state"))))
        .list();
  }

  void save(List<KnownPeriod> periods) {
    database
        .sql(
            """
            insert into allowance_period
              (tenant_id, subscription_id, item_ref, period_start, period_end, state)
            select :tenant, (p -> 'key' ->> 'subscriptionId')::uuid, (p -> 'key' ->> 'itemRef')::uuid,
                   (p -> 'key' ->> 'periodStart')::date, (p ->> 'periodEnd')::date, p ->> 'state'
              from jsonb_array_elements(cast(:periods as jsonb)) as p
            on conflict (tenant_id, subscription_id, item_ref, period_start) do update
              set period_end = excluded.period_end, state = excluded.state
            """)
        .param("tenant", TenantContext.require())
        .param("periods", Json.text(periods))
        .update();
  }

  void renewAt(UUID account, Instant moment) {
    database
        .sql("update charging_account set renew_at = cast(? as timestamptz) where id = ?")
        .params(moment == null ? null : Timestamp.from(moment), account)
        .update();
  }
}
