alter table charge add column period_end date;

create unique index charge_reversed_once on charge (tenant_id, reverses, event_end)
  where reverses is not null;

create table record_outcome (
  tenant_id uuid not null,
  dedupe_key bytea not null check (octet_length(dedupe_key) = 32),
  match_id uuid not null,
  event_day date not null,
  outcome varchar(14) not null
    check (outcome in ('RATED', 'PARTLY_FUNDED', 'UNFUNDED', 'MATCHED')),
  units bigint not null check (units >= 0),
  primary key (tenant_id, dedupe_key)
);

select enable_tenant_rls('record_outcome');

grant select, insert on record_outcome to charging_app;

create or replace function record_charges(charges jsonb) returns void
language sql set search_path = public, pg_temp
set plan_cache_mode = force_generic_plan as $$
  insert into charge (id, tenant_id, source, source_ref, match_id, rating_version, account_id,
    subscription_id, rating_group, event_start, event_end, units, allowance_units, money_units,
    billed_units, net, tax, gross, currency, offering_version_id, tax_category, period_start,
    period_end, explanation, reverses)
  select c.id, current_setting('app.tenant_id')::uuid, c.source, c."sourceRef", c."matchId",
    c."ratingVersion", c."accountId", c."subscriptionId", c."ratingGroup", c."eventStart",
    c."eventEnd", c.units, c."allowanceUnits", c."moneyUnits", c."billedUnits", c.net, c.tax,
    c.gross, c.currency, c."offeringVersionId", c."taxCategory", c."periodStart", c."periodEnd",
    c.explanation, c.reverses
  from jsonb_to_recordset(charges) as c (
    id uuid, source text, "sourceRef" text, "matchId" uuid, "ratingVersion" int, "accountId" uuid,
    "subscriptionId" uuid, "ratingGroup" int, "eventStart" timestamptz, "eventEnd" timestamptz,
    units numeric, "allowanceUnits" numeric, "moneyUnits" numeric, "billedUnits" numeric,
    net numeric, tax numeric, gross numeric, currency text, "offeringVersionId" uuid,
    "taxCategory" text, "periodStart" date, "periodEnd" date, explanation jsonb, reverses uuid)
$$;

create function record_scenes(records jsonb, now_is timestamptz) returns jsonb
language plpgsql set search_path = public, pg_temp
set plan_cache_mode = force_generic_plan as $$
declare
  scenes jsonb;
begin
  select jsonb_agg(session_scene(r.asked, now_is) order by r.place) into scenes
    from jsonb_array_elements(records) with ordinality as r (asked, place);
  return jsonb_build_object(
    'scenes', scenes,
    'booked', (
      select coalesce(jsonb_agg(encode(o.dedupe_key, 'hex')), '[]')
        from record_outcome o
       where o.dedupe_key = any(array(
               select decode(r ->> 'key', 'hex') from jsonb_array_elements(records) as r))));
end
$$;

create function record_write(works jsonb, outcomes jsonb) returns bigint
language plpgsql set search_path = public, pg_temp
set plan_cache_mode = force_generic_plan as $$
declare
  work jsonb;
begin
  for work in select w from jsonb_array_elements(works) as w loop
    perform session_write(work);
  end loop;
  insert into record_outcome (tenant_id, dedupe_key, match_id, event_day, outcome, units)
  select current_setting('app.tenant_id')::uuid, decode(o.key, 'hex'), o."matchId", o."eventDay",
         o.outcome, o.units
    from jsonb_to_recordset(outcomes) as o (
      key text, "matchId" uuid, "eventDay" date, outcome text, units bigint);
  return (
    select count(*)
      from jsonb_array_elements(works) as w, jsonb_array_elements(w -> 'charges') as c
     where (c ->> 'periodEnd')::date <= (
             select max(m.period_end) from cutoff_marker m where m.txid < pg_current_xact_id()));
end
$$;

create index charge_of_period on charge (tenant_id, period_end) include (txid, net);

alter table tenant add column usage_hold_hours smallint not null default 6
  check (usage_hold_hours between 0 and 72);

create table cutoff_marker (
  tenant_id uuid not null,
  cycle_day smallint not null check (cycle_day between 1 and 31),
  period_start date not null,
  period_end date not null,
  cut_at timestamptz not null,
  hold_hours smallint not null check (hold_hours between 0 and 72),
  txid xid8 not null default pg_current_xact_id(),
  charge_count bigint,
  net_sum numeric(19, 6),
  written_at timestamptz not null,
  sent_at timestamptz,
  primary key (tenant_id, cycle_day, period_end),
  check (period_start < period_end),
  check ((charge_count is null) = (sent_at is null)),
  check ((net_sum is null) = (sent_at is null))
);

create index cutoff_marker_waiting on cutoff_marker (tenant_id, cut_at) where sent_at is null;
create index cutoff_marker_of_date on cutoff_marker (tenant_id, period_end desc);

select enable_tenant_rls('cutoff_marker');

grant select, insert, update (charge_count, net_sum, sent_at) on cutoff_marker to charging_app;

create or replace function held_payload(type text, tenant uuid, payload jsonb, txid xid8)
returns jsonb
language plpgsql set search_path = public, pg_temp as $$
#variable_conflict use_column
declare
  marker cutoff_marker;
begin
  if held_payload.type <> 'cutoff.reached' then
    return held_payload.payload;
  end if;
  perform set_config('app.tenant_id', held_payload.tenant::text, true);
  select m.* into strict marker
    from cutoff_marker m
   where m.cycle_day = (held_payload.payload ->> 'cycleDay')::smallint
     and m.period_end = (held_payload.payload ->> 'periodEnd')::date;
  if marker.sent_at is null then
    select m.charge_count, m.net_sum into marker.charge_count, marker.net_sum
      from cutoff_marker m
     where m.period_end = marker.period_end and m.txid = marker.txid and m.sent_at is not null
     limit 1;
    if marker.charge_count is null then
      select count(*), coalesce(sum(c.net), 0) into marker.charge_count, marker.net_sum
        from charge c
       where c.period_end = marker.period_end and c.txid < marker.txid;
    end if;
    update cutoff_marker m
       set charge_count = marker.charge_count, net_sum = marker.net_sum, sent_at = clock_timestamp()
     where m.cycle_day = marker.cycle_day and m.period_end = marker.period_end;
  end if;
  return held_payload.payload || jsonb_build_object(
    'txid', marker.txid::text::bigint,
    'chargeCount', marker.charge_count,
    'netSum', marker.net_sum::text);
end
$$;

create or replace function verify_buckets() returns table (bucket_id uuid, fault text)
language sql stable set search_path = public, pg_temp as $$
  select b.id, 'the entries do not add up to the bucket'
    from bucket b
    left join (
      select e.bucket_id, sum(e.d_granted) as granted, sum(e.d_used) as used, sum(e.d_reserved) as reserved
        from balance_entry e
       group by e.bucket_id) e on e.bucket_id = b.id
   where (b.granted, b.used, b.reserved)
      is distinct from (coalesce(e.granted, 0), coalesce(e.used, 0), coalesce(e.reserved, 0))
  union all
  select b.id, 'more is used than there was'
    from bucket b
   where (b.role = 'FUNDING' and b.granted - b.used - b.reserved < 0) or b.used < 0 or b.reserved < 0
  union all
  select r.reverses, 'a reversal without its charge'
    from charge r
   where r.reverses is not null
     and not exists (
       select from charge c
        where c.tenant_id = r.tenant_id and c.id = r.reverses and c.event_end = r.event_end)
$$;

create function charge_row(c charge) returns jsonb
language sql stable set search_path = public, pg_temp
set plan_cache_mode = force_generic_plan as $$
  select jsonb_build_object(
    'id', c.id, 'source', c.source, 'sourceRef', c.source_ref, 'matchId', c.match_id,
    'ratingVersion', c.rating_version, 'accountId', c.account_id,
    'subscriptionId', c.subscription_id, 'ratingGroup', c.rating_group,
    'eventStart', c.event_start, 'eventEnd', c.event_end, 'units', c.units::text,
    'allowanceUnits', c.allowance_units::text, 'moneyUnits', c.money_units::text,
    'billedUnits', c.billed_units::text, 'net', c.net::text, 'tax', c.tax::text,
    'gross', c.gross::text, 'currency', c.currency, 'offeringVersionId', c.offering_version_id,
    'taxCategory', c.tax_category, 'periodStart', c.period_start, 'periodEnd', c.period_end,
    'explanation', c.explanation, 'reverses', c.reverses)
$$;

create or replace function record_unfunded(unfunded jsonb) returns uuid[]
language plpgsql set search_path = public, pg_temp
set plan_cache_mode = force_generic_plan as $$
declare
  made uuid[];
begin
  with kept as (
    insert into unfunded_usage (id, tenant_id, reason, session_id, match_id, account_id,
      subscriber_token, rating_group, units, value_at_list, source_ref, rating_version, at)
    select u.id, current_setting('app.tenant_id')::uuid, u.reason, u."sessionId", u."matchId",
      u."accountId", decode(u."subscriberToken", 'hex'), u."ratingGroup", u.units,
      u."valueAtList", u."sourceRef", u."ratingVersion", u.at
    from jsonb_to_recordset(unfunded) as u (
      id uuid, reason text, "sessionId" uuid, "matchId" uuid, "accountId" uuid,
      "subscriberToken" text, "ratingGroup" int, units numeric, "valueAtList" numeric,
      "sourceRef" text, "ratingVersion" int, at timestamptz)
    on conflict do nothing
    returning id
  )
  select coalesce(array_agg(id), '{}') into made from kept;
  perform send_events((
    select coalesce(jsonb_agg(u -> 'event'), '[]')
      from jsonb_array_elements(unfunded) as u
     where (u ->> 'id')::uuid = any(made) and u ? 'event'));
  return made;
end
$$;

create table rerating_job (
  id uuid not null,
  tenant_id uuid not null,
  account_ids uuid[] check (cardinality(account_ids) between 1 and 100),
  offering_version_id uuid,
  new_offering_version_id uuid not null,
  from_at timestamptz not null,
  to_at timestamptz not null,
  reason varchar(500) not null,
  dry_run boolean not null,
  state varchar(8) not null
    check (state in ('PLANNED', 'COMPARED', 'APPROVED', 'RUNNING', 'DONE', 'FAILED')),
  requested_by varchar(100) not null,
  requested_at timestamptz not null,
  approved_by varchar(100),
  approved_at timestamptz,
  charge_count int check (charge_count >= 0),
  old_sum numeric(19, 6),
  new_sum numeric(19, 6),
  unfunded_units numeric(24, 6),
  done_count int not null default 0 check (done_count >= 0),
  done_old_sum numeric(19, 6) not null default 0,
  done_new_sum numeric(19, 6) not null default 0,
  last_account_id uuid,
  last_match_id uuid,
  failure varchar(30),
  finished_at timestamptz,
  primary key (tenant_id, id),
  constraint rerating_job_four_eyes check (approved_by <> requested_by),
  check (num_nonnulls(account_ids, offering_version_id) = 1),
  check (from_at < to_at),
  check ((approved_by is null) = (approved_at is null)),
  check (state not in ('APPROVED', 'RUNNING', 'DONE') or approved_by is not null and not dry_run),
  check ((state = 'FAILED') = (failure is not null)),
  check ((state in ('DONE', 'FAILED')) = (finished_at is not null))
);

select enable_tenant_rls('rerating_job');

grant select, insert, update (state, approved_by, approved_at, charge_count, old_sum, new_sum,
  unfunded_units, done_count, done_old_sum, done_new_sum, last_account_id, last_match_id, failure,
  finished_at) on rerating_job to charging_app;

create function usage_row(c charge) returns jsonb
language sql stable set search_path = public, pg_temp
set plan_cache_mode = force_generic_plan as $$
  select jsonb_build_object(
    'charge', charge_row(c),
    'line', (
      select coalesce(l.msisdn, l.access_ref) from charged_subscription l
       where l.id = c.subscription_id),
    'late', exists (
      select from cutoff_marker m where m.period_end >= c.period_end and m.txid < c.txid),
    'reversedBy', (
      select r.id from charge r where r.reverses = c.id and r.event_end = c.event_end))
$$;

create function rerating_scene(matches uuid[]) returns jsonb
language sql stable set search_path = public, pg_temp
set plan_cache_mode = force_generic_plan as $$
  select coalesce(jsonb_agg(jsonb_build_object(
           'line', m.subscription_id, 'match', match_row(m), 'version', m.rating_version,
           'open', exists (
             select from charging_session s where s.id = m.live_session_id and s.state = 'OPEN'),
           'charges', (
             select coalesce(jsonb_agg(charge_row(c) order by c.event_end, c.id), '[]')
               from charge c
              where c.match_id = m.id and c.source <> 'REVERSAL'
                and not exists (
                  select from charge r where r.reverses = c.id and r.event_end = c.event_end)))
           order by m.id), '[]')
    from usage_match m
   where m.id = any(matches)
$$;

create function rerating_write(works jsonb) returns void
language plpgsql set search_path = public, pg_temp
set plan_cache_mode = force_generic_plan as $$
declare
  work jsonb;
begin
  for work in select w from jsonb_array_elements(works) as w loop
    perform session_write(work);
  end loop;
  update usage_match m
     set rating_version = m.rating_version + 1
    from jsonb_array_elements(works) as w
   where m.id = (w -> 'matches' -> 0 ->> 'id')::uuid;
end
$$;

create function rerating_step(job uuid, account uuid, match uuid) returns jsonb
language plpgsql stable set search_path = public, pg_temp
set plan_cache_mode = force_generic_plan as $$
declare
  asked rerating_job;
  found_matches uuid[] := '{}';
  next_account uuid;
begin
  select j.* into strict asked from rerating_job j where j.id = rerating_step.job;
  if account is not null then
    select coalesce(array_agg(near.match_id order by near.match_id), '{}') into found_matches
      from (
        select distinct c.match_id
          from charge c
         where c.account_id = rerating_step.account
           and c.match_id > coalesce(rerating_step.match, '00000000-0000-0000-0000-000000000000')
           and c.rating_group is not null and c.source <> 'REVERSAL'
           and c.event_end >= asked.from_at and c.event_end < asked.to_at
           and (asked.offering_version_id is null
             or c.offering_version_id = asked.offering_version_id)
           and not exists (
             select from charge r where r.reverses = c.id and r.event_end = c.event_end)
         order by c.match_id
         limit 50) near;
  end if;
  if cardinality(found_matches) = 0 then
    with page as (
      select a.id from charging_account a
       where a.id > coalesce(rerating_step.account, '00000000-0000-0000-0000-000000000000')
         and (asked.account_ids is null or a.id = any(asked.account_ids))
       order by a.id
       limit 500
    ), used as (
      select s.id from page s
       where exists (
         select from charge c
          where c.account_id = s.id and c.rating_group is not null and c.source <> 'REVERSAL'
            and c.event_end >= asked.from_at and c.event_end < asked.to_at
            and (asked.offering_version_id is null
              or c.offering_version_id = asked.offering_version_id))
       order by s.id
       limit 1
    )
    select coalesce((select id from used), (select id from page order by id desc limit 1))
      into next_account;
  end if;
  return jsonb_build_object('matches', to_jsonb(found_matches), 'nextAccount', next_account);
end
$$;

create function rerating_meets_open_session(job uuid) returns boolean
language sql stable set search_path = public, pg_temp
set plan_cache_mode = force_generic_plan as $$
  select exists (
    select from rerating_job j
      join charging_session s on s.state = 'OPEN'
        and (j.account_ids is null or s.account_id = any(j.account_ids))
      join usage_match m on m.live_session_id = s.id and m.kind = 'SESSION'
      join charge c on c.match_id = m.id
     where j.id = job
       and c.event_end >= j.from_at and c.event_end < j.to_at
       and (j.offering_version_id is null or c.offering_version_id = j.offering_version_id))
$$;

create function rerating_row(j rerating_job) returns jsonb
language sql stable set search_path = public, pg_temp
set plan_cache_mode = force_generic_plan as $$
  select jsonb_build_object(
    'id', j.id, 'accountIds', to_jsonb(j.account_ids),
    'offeringVersionId', j.offering_version_id,
    'newOfferingVersionId', j.new_offering_version_id, 'from', j.from_at, 'to', j.to_at,
    'reason', j.reason, 'dryRun', j.dry_run, 'state', j.state, 'requestedBy', j.requested_by,
    'requestedAt', j.requested_at, 'approvedBy', j.approved_by, 'approvedAt', j.approved_at,
    'charges', j.charge_count, 'oldSum', j.old_sum::text, 'newSum', j.new_sum::text,
    'unfundedUnits', j.unfunded_units::text, 'doneCharges', j.done_count,
    'doneOldSum', j.done_old_sum::text, 'doneNewSum', j.done_new_sum::text,
    'lastAccountId', j.last_account_id, 'lastMatchId', j.last_match_id, 'failure', j.failure,
    'finishedAt', j.finished_at, 'currency', (
      select t.currency from tenant t where t.id = j.tenant_id),
    'offer', (
      select p.content ->> 'name' from price_plan_snapshot p
       where p.offering_version_id = j.offering_version_id),
    'newOffer', (
      select p.content ->> 'name' from price_plan_snapshot p
       where p.offering_version_id = j.new_offering_version_id))
$$;
