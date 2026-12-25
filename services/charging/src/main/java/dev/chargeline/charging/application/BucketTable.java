package dev.chargeline.charging.application;

import dev.chargeline.charging.domain.Account;
import dev.chargeline.charging.domain.Arrangement.NewEnd;
import dev.chargeline.charging.domain.Bucket;
import dev.chargeline.charging.domain.Cycle;
import dev.chargeline.charging.domain.Movement;
import dev.chargeline.platform.core.CycleDay;
import dev.chargeline.platform.core.TenantContext;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class BucketTable {

  record Moved(int count, UUID stopsAtItsLimit) {}

  private record AccountRow(
      UUID id,
      UUID customerId,
      Account.Kind kind,
      String currency,
      String zone,
      int cycleDay,
      Integer nextCycleDay,
      LocalDate nextCycleFrom,
      LocalDate cycleFrom,
      BigDecimal creditLimit,
      long sourceVersion,
      Timestamp renewAt,
      long txid) {

    Account account() {
      return new Account(
          id,
          customerId,
          kind,
          currency,
          new Cycle(
              new CycleDay(cycleDay, nextCycleDay, nextCycleFrom), cycleFrom, ZoneId.of(zone)),
          creditLimit,
          sourceVersion,
          renewAt == null ? null : renewAt.toInstant(),
          txid);
    }
  }

  private static final String ACCOUNT =
      """
      select id, customer_id, kind, currency, zone, cycle_day, next_cycle_day, next_cycle_from,
             cycle_from, credit_limit, source_version, renew_at,
             pg_current_xact_id()::text::bigint as txid
        from charging_account
       where id = ?
         for update
      """;

  private static final String ACCOUNT_AS_IT_IS =
      """
      select id, customer_id, kind, currency, zone, cycle_day, next_cycle_day, next_cycle_from,
             cycle_from, credit_limit, source_version, renew_at, 0 as txid
        from charging_account
       where id = ?
      """;

  private static final String BUCKETS =
      """
      select coalesce(jsonb_agg(jsonb_build_object(
               'id', id, 'accountId', account_id, 'subscriptionId', subscription_id, 'kind', kind,
               'unit', unit, 'liftedAt', lifted_at, 'ratingGroups', to_jsonb(rating_groups),
               'granted', granted::text, 'used', used::text, 'reserved', reserved::text,
               'priority', priority, 'validFrom', valid_from, 'validTo', valid_to,
               'source', source, 'sourceRef', source_ref)
             order by valid_to, priority, id), '[]')
        from bucket
       where account_id = ? and valid_to > ?
      """;

  private static final String INSERT =
      """
      insert into bucket (id, tenant_id, account_id, subscription_id, role, kind, unit,
        rating_groups, priority, valid_from, valid_to, source, source_ref)
      select id, :tenant, "accountId", "subscriptionId",
        case when kind in ('CREDIT', 'CAP') then 'LIMIT' else 'FUNDING' end, kind, unit,
        array(select jsonb_array_elements_text("ratingGroups")::int), priority, "validFrom",
        "validTo", source, "sourceRef"
      from jsonb_to_recordset(cast(:buckets as jsonb)) as made (
        id uuid, "accountId" uuid, "subscriptionId" uuid, kind text, unit text,
        "ratingGroups" jsonb, priority int, "validFrom" timestamptz, "validTo" timestamptz,
        source text, "sourceRef" text)
      """;

  private static final String MOVE =
      """
      with booked as (
        insert into balance_entry
          (tenant_id, bucket_id, kind, d_granted, d_used, d_reserved, ref_type, ref_id)
        select :tenant, "bucketId", kind, granted, used, reserved, "refType", "refId"
        from jsonb_to_recordset(cast(:movements as jsonb)) as moved (
          "bucketId" uuid, kind text, granted numeric, used numeric, reserved numeric,
          "refType" text, "refId" text)
        on conflict do nothing
        returning bucket_id, d_granted, d_used, d_reserved
      ), sums as (
        select bucket_id, sum(d_granted) as granted, sum(d_used) as used,
               sum(d_reserved) as reserved
          from booked
         group by bucket_id
      ), moved as (
      update bucket b
         set granted = b.granted + s.granted, used = b.used + s.used,
             reserved = b.reserved + s.reserved
        from sums s
       where b.id = s.bucket_id
      returning b.id,
        (b.role = 'LIMIT' and b.lifted_at is null and s.reserved > 0
          and b.granted - b.used - b.reserved < 0) as stops)
      select count(*) as count, (array_agg(id) filter (where stops))[1] as stops_at_its_limit
        from moved
      """;

  private final JdbcClient database;

  BucketTable(JdbcClient database) {
    this.database = database;
  }

  void waitAtMost(String patience) {
    database
        .sql("select set_config('lock_timeout', ?, true)")
        .param(patience)
        .query(String.class)
        .single();
  }

  Optional<Account> lock(UUID account) {
    return account(ACCOUNT, account);
  }

  Optional<Account> look(UUID account) {
    return account(ACCOUNT_AS_IT_IS, account);
  }

  private Optional<Account> account(String query, UUID account) {
    return database
        .sql(query)
        .param(account)
        .query(AccountRow.class)
        .optional()
        .map(AccountRow::account);
  }

  List<Bucket> living(UUID account, Instant now) {
    return List.of(
        Json.MAPPER.readValue(
            database.sql(BUCKETS).params(account, Timestamp.from(now)).query(String.class).single(),
            Bucket[].class));
  }

  void insert(List<Bucket> buckets) {
    database
        .sql(INSERT)
        .param("tenant", TenantContext.require())
        .param("buckets", Json.text(buckets))
        .update();
  }

  Moved move(List<Movement> movements) {
    return database
        .sql(MOVE)
        .param("tenant", TenantContext.require())
        .param("movements", Json.text(movements))
        .query(Moved.class)
        .single();
  }

  void end(List<NewEnd> ends) {
    database
        .sql(
            """
            update bucket b set valid_to = e."validTo"
              from jsonb_to_recordset(cast(? as jsonb)) as e ("bucketId" uuid, "validTo" timestamptz)
             where b.id = e."bucketId"
            """)
        .param(Json.text(ends))
        .update();
  }
}
