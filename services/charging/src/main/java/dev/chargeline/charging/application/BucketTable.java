package dev.chargeline.charging.application;

import dev.chargeline.charging.domain.Account;
import dev.chargeline.charging.domain.Arrangement.NewEnd;
import dev.chargeline.charging.domain.Bucket;
import dev.chargeline.charging.domain.Movement;
import dev.chargeline.platform.core.TenantContext;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class BucketTable {

  record Moved(int count, UUID stopsAtItsLimit) {}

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
               'source', source, 'sourceRef', source_ref, 'warnRatio', warn_ratio::text,
               'extraNoticeAmount', extra_notice_amount::text)
             order by valid_to, priority, id), '[]')
        from bucket
       where account_id = ? and valid_to > ?
      """;

  private static final String INSERT =
      """
      insert into bucket (id, tenant_id, account_id, subscription_id, role, kind, unit,
        rating_groups, priority, valid_from, valid_to, source, source_ref, warn_ratio,
        extra_notice_amount)
      select id, :tenant, "accountId", "subscriptionId",
        case when kind in ('CREDIT', 'CAP') then 'LIMIT' else 'FUNDING' end, kind, unit,
        array(select jsonb_array_elements_text("ratingGroups")::int), priority, "validFrom",
        "validTo", source, "sourceRef", "warnRatio", "extraNoticeAmount"
      from jsonb_to_recordset(cast(:buckets as jsonb)) as made (
        id uuid, "accountId" uuid, "subscriptionId" uuid, kind text, unit text,
        "ratingGroups" jsonb, priority int, "validFrom" timestamptz, "validTo" timestamptz,
        source text, "sourceRef" text, "warnRatio" numeric, "extraNoticeAmount" numeric)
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

  Set<String> known(List<Bucket> caps) {
    return database
        .sql("select source_ref from bucket where source = 'ACCOUNT' and source_ref = any(?)")
        .param(caps.stream().map(Bucket::sourceRef).toArray(String[]::new))
        .query(String.class)
        .set();
  }

  Set<UUID> stillUsed(List<UUID> ids, Instant since) {
    return database
        .sql("select id from bucket where id = any(?) and (role = 'LIMIT' or valid_to > ?)")
        .params(ids.toArray(UUID[]::new), Timestamp.from(since))
        .query(UUID.class)
        .set();
  }

  Moved move(List<Movement> movements) {
    return database
        .sql("select moved as count, stops_at_its_limit from move_buckets(cast(? as jsonb))")
        .param(Json.text(movements))
        .query(Moved.class)
        .single();
  }

  void lift(UUID bucket, Instant now) {
    database
        .sql("update bucket set lifted_at = ? where id = ?")
        .params(Timestamp.from(now), bucket)
        .update();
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
