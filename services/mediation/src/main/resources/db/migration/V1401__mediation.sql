create extension if not exists btree_gist;

alter function ensure_month_partitions(regclass, date, date) set timezone = 'UTC';

create table usage_source (
  id uuid not null,
  tenant_id uuid not null,
  code varchar(20) not null check (code ~ '^[A-Z0-9][A-Z0-9-]{1,19}$'),
  format varchar(12) not null check (format in ('clg-csv-1', 'clg-jsonl-1')),
  state varchar(8) not null default 'ACTIVE' check (state in ('ACTIVE', 'INACTIVE')),
  last_file_seq bigint,
  last_file_at timestamptz,
  expected_every_minutes int not null check (expected_every_minutes > 0),
  overlaps_live boolean not null default true,
  created_at timestamptz not null default now(),
  primary key (tenant_id, id),
  unique (tenant_id, code)
);

create table usage_file (
  id uuid not null,
  tenant_id uuid not null,
  source_id uuid not null,
  file_name varchar(200) not null,
  sha256 bytea not null check (length(sha256) = 32),
  size_bytes bigint not null check (size_bytes > 0),
  file_seq bigint not null check (file_seq >= 0),
  state varchar(10) not null default 'RECEIVED'
    check (state in ('RECEIVED', 'PROCESSING', 'DONE', 'REJECTED')),
  record_count bigint check (record_count >= 0),
  received_count bigint not null default 0,
  accepted_count bigint not null default 0,
  duplicate_count bigint not null default 0,
  suspended_count bigint not null default 0,
  rejected_count bigint not null default 0,
  last_chunk int not null default 0,
  reject_reason varchar(40),
  reject_line bigint,
  uploaded_by varchar(80) not null,
  received_at timestamptz not null,
  finished_at timestamptz,
  primary key (tenant_id, id),
  unique (tenant_id, sha256),
  foreign key (tenant_id, source_id) references usage_source (tenant_id, id),
  constraint usage_file_in_balance check (
    received_count = accepted_count + duplicate_count + suspended_count + rejected_count
    and least(accepted_count, duplicate_count, suspended_count, rejected_count) >= 0),
  constraint usage_file_complete check (state <> 'DONE' or received_count = record_count),
  check ((state = 'REJECTED') = (reject_reason is not null)),
  check ((state in ('DONE', 'REJECTED')) = (finished_at is not null))
) with (fillfactor = 80);

create unique index usage_file_sequence on usage_file (tenant_id, source_id, file_seq)
  where state <> 'REJECTED';
create index usage_file_of_source on usage_file (tenant_id, source_id, id);

create table file_gap (
  tenant_id uuid not null,
  source_id uuid not null,
  from_seq bigint not null,
  to_seq bigint not null,
  opened_at timestamptz not null,
  primary key (tenant_id, source_id, from_seq),
  foreign key (tenant_id, source_id) references usage_source (tenant_id, id),
  check (from_seq <= to_seq)
);

create table usage_record (
  tenant_id uuid not null,
  event_day date not null,
  dedupe_key bytea not null check (length(dedupe_key) = 32),
  content_hash bytea not null check (length(content_hash) = 32),
  source_id uuid not null,
  file_id uuid,
  record_ref varchar(64) collate "C" not null,
  part_no int not null check (part_no > 0),
  is_final boolean not null,
  subscription_id uuid not null,
  billing_account_id uuid not null,
  rating_group int not null,
  start_at timestamptz not null,
  end_at timestamptz not null,
  units bigint not null check (units >= 0),
  uplink bigint,
  downlink bigint,
  charging_id varchar(60) collate "C",
  serving_network varchar(6),
  received_at timestamptz not null,
  primary key (tenant_id, event_day, dedupe_key),
  check (start_at <= end_at),
  check (event_day = (start_at at time zone 'UTC')::date)
) partition by range (event_day);

create index usage_record_by_reference on usage_record (tenant_id, source_id, record_ref, part_no);

select ensure_month_partitions('usage_record', (now() - interval '4 months')::date, (now() + interval '3 months')::date);

create table suspense_discard_request (
  id uuid not null,
  tenant_id uuid not null,
  reason varchar(20),
  note varchar(500) not null,
  record_count int not null check (record_count between 1 and 10000),
  units_total numeric(30, 0) not null,
  contents jsonb not null,
  state varchar(8) not null default 'OPEN'
    check (state in ('OPEN', 'APPROVED', 'REJECTED', 'EXPIRED')),
  requested_by varchar(80) not null,
  requested_at timestamptz not null,
  decided_by varchar(80),
  decided_at timestamptz,
  primary key (tenant_id, id),
  constraint discard_four_eyes check (decided_by is null or decided_by <> requested_by),
  check ((state in ('APPROVED', 'REJECTED')) = (decided_by is not null)),
  check ((state = 'OPEN') = (decided_at is null))
);

create index discard_request_by_state on suspense_discard_request (tenant_id, state, id);

create table suspense_record (
  id uuid not null,
  tenant_id uuid not null,
  source_id uuid not null,
  file_id uuid,
  reason varchar(20) not null check (reason in ('UNKNOWN_IDENTIFIER', 'NO_OWNER_AT_TIME',
    'UNKNOWN_RATING_GROUP', 'FUTURE_EVENT', 'TOO_OLD', 'BAD_VALUE', 'CONFLICT')),
  raw jsonb not null,
  fix jsonb not null default '{}',
  units numeric(30, 0) not null check (units >= 0),
  counted_day date not null,
  state varchar(13) not null default 'OPEN'
    check (state in ('OPEN', 'DISCARD_ASKED', 'REPROCESSED', 'DISCARDED')),
  discard_request_id uuid,
  attempts int not null default 0,
  next_try_at timestamptz,
  decided_by varchar(80),
  received_at timestamptz not null,
  primary key (tenant_id, id),
  foreign key (tenant_id, source_id) references usage_source (tenant_id, id),
  foreign key (tenant_id, file_id) references usage_file (tenant_id, id),
  foreign key (tenant_id, discard_request_id) references suspense_discard_request (tenant_id, id),
  check ((state in ('DISCARD_ASKED', 'DISCARDED')) = (discard_request_id is not null)),
  check ((state = 'DISCARDED') = (decided_by is not null))
) with (fillfactor = 80);

create index suspense_waiting on suspense_record (tenant_id, id)
  where state in ('OPEN', 'DISCARD_ASKED');
create index suspense_by_reason on suspense_record (tenant_id, reason, id)
  where state in ('OPEN', 'DISCARD_ASKED');
create index suspense_to_retry on suspense_record (tenant_id, next_try_at)
  where state = 'OPEN' and next_try_at is not null;
create index suspense_of_request on suspense_record (tenant_id, discard_request_id)
  where discard_request_id is not null;

create index suspense_by_day on suspense_record (tenant_id, source_id, counted_day);

create function discard_needs_approval() returns trigger
language plpgsql set search_path = public, pg_temp as $$
begin
  if exists (
    select from changed c
      left join suspense_discard_request r on r.id = c.discard_request_id
     where c.state = 'DISCARDED'
       and (r.state is distinct from 'APPROVED' or r.decided_by is distinct from c.decided_by))
  then
    raise check_violation using message = 'an approved request is missing';
  end if;
  return null;
end
$$;

create trigger discard_needs_approval after update on suspense_record
  referencing new table as changed
  for each statement execute function discard_needs_approval();

create table usage_day (
  tenant_id uuid not null,
  source_id uuid not null,
  event_day date not null,
  received_count bigint not null default 0,
  accepted_count bigint not null default 0,
  duplicate_count bigint not null default 0,
  suspended_count bigint not null default 0,
  rejected_count bigint not null default 0,
  is_changed boolean not null default true,
  primary key (tenant_id, source_id, event_day),
  foreign key (tenant_id, source_id) references usage_source (tenant_id, id)
) with (fillfactor = 80);

create index usage_day_changed on usage_day (tenant_id) where is_changed;

create table mapped_line (
  id uuid not null,
  tenant_id uuid not null,
  billing_account_id uuid not null,
  supi varchar(40) collate "C",
  msisdn varchar(40) collate "C",
  access_ref varchar(40) collate "C",
  source_version bigint not null,
  primary key (tenant_id, id)
);

create table identifier_map (
  tenant_id uuid not null,
  kind varchar(10) not null check (kind in ('SUPI', 'MSISDN', 'ACCESS_REF')),
  value varchar(40) collate "C" not null,
  valid_from timestamptz not null,
  valid_to timestamptz,
  subscription_id uuid not null,
  billing_account_id uuid not null,
  primary key (tenant_id, kind, value, valid_from),
  constraint one_owner_at_a_time
    exclude using gist (tenant_id with =, kind with =, value with =,
      tstzrange(valid_from, valid_to) with &&)
);

create function map_lines(facts jsonb) returns void
language plpgsql set search_path = public, pg_temp as $$
declare
  asker uuid := current_setting('app.tenant_id')::uuid;
  fact record;
  known mapped_line;
  held record;
  since timestamptz;
  next_owner timestamptz;
begin
  for fact in
    select f.*
      from rows from (jsonb_to_recordset(facts) as (
             "subscriptionId" uuid, "accountId" uuid, version bigint, state text, supi text,
             msisdn text, "accessRef" text, "effectiveAt" timestamptz, "activatedAt" timestamptz,
             "terminatedAt" timestamptz)) with ordinality as f
     order by f.ordinality
  loop
    select * into known from mapped_line where id = fact."subscriptionId" for update;
    continue when known.source_version >= fact.version;
    since := case when known.id is null then fact."activatedAt" else fact."effectiveAt" end;

    for held in
      select *
        from (values ('SUPI', known.supi, fact.supi), ('MSISDN', known.msisdn, fact.msisdn),
                     ('ACCESS_REF', known.access_ref, fact."accessRef")) as v (kind, before, after)
       where before is distinct from after
    loop
      if held.before is not null then
        perform end_identifier(held.kind, held.before, fact."subscriptionId", since);
      end if;
      if held.after is not null then
        update identifier_map set valid_to = since
         where kind = held.kind and value = held.after and valid_from < since
           and (valid_to is null or valid_to > since);
        select min(valid_from) into next_owner
          from identifier_map
         where kind = held.kind and value = held.after and valid_from >= since;
        if next_owner is null or since < next_owner then
          insert into identifier_map (tenant_id, kind, value, valid_from, valid_to,
            subscription_id, billing_account_id)
          values (asker, held.kind, held.after, since, next_owner, fact."subscriptionId",
            fact."accountId");
        end if;
      end if;
    end loop;

    if fact.state = 'TERMINATED' then
      perform end_identifier(v.kind, v.value, fact."subscriptionId", fact."terminatedAt")
         from (values ('SUPI', fact.supi), ('MSISDN', fact.msisdn),
                      ('ACCESS_REF', fact."accessRef")) as v (kind, value)
        where v.value is not null;
    end if;

    insert into mapped_line (id, tenant_id, billing_account_id, supi, msisdn, access_ref,
      source_version)
    values (fact."subscriptionId", asker, fact."accountId", fact.supi, fact.msisdn,
      fact."accessRef", fact.version)
    on conflict (tenant_id, id) do update
      set supi = excluded.supi, msisdn = excluded.msisdn, access_ref = excluded.access_ref,
          source_version = excluded.source_version;
  end loop;
end
$$;

create function end_identifier(of_kind text, of_value text, line uuid, moment timestamptz) returns void
language sql set search_path = public, pg_temp as $$
  delete from identifier_map
   where kind = of_kind and value = of_value and subscription_id = line and valid_from >= moment;
  update identifier_map set valid_to = moment
   where kind = of_kind and value = of_value and subscription_id = line and valid_from < moment
     and (valid_to is null or valid_to > moment);
$$;

create function add_counts(files jsonb, days jsonb) returns void
language sql set search_path = public, pg_temp as $$
  update usage_file f
     set received_count = f.received_count + d.accepted + d.duplicate + d.suspended,
         accepted_count = f.accepted_count + d.accepted,
         duplicate_count = f.duplicate_count + d.duplicate,
         suspended_count = f.suspended_count + d.suspended
    from jsonb_to_recordset(files) as d (
      "fileId" uuid, accepted bigint, duplicate bigint, suspended bigint)
   where f.id = d."fileId";

  insert into usage_day as u (tenant_id, source_id, event_day, received_count, accepted_count,
    duplicate_count, suspended_count, rejected_count)
  select current_setting('app.tenant_id')::uuid, d."sourceId", d.day,
         d.accepted + d.duplicate + d.suspended + d.rejected, d.accepted, d.duplicate,
         d.suspended, d.rejected
    from jsonb_to_recordset(days) as d (
      "sourceId" uuid, day date, accepted bigint, duplicate bigint, suspended bigint,
      rejected bigint)
   order by d."sourceId", d.day
  on conflict (tenant_id, source_id, event_day) do update
    set received_count = u.received_count + excluded.received_count,
        accepted_count = u.accepted_count + excluded.accepted_count,
        duplicate_count = u.duplicate_count + excluded.duplicate_count,
        suspended_count = u.suspended_count + excluded.suspended_count,
        rejected_count = u.rejected_count + excluded.rejected_count,
        is_changed = true;
$$;

create function move_sequence(source uuid, arrived bigint, now_is timestamptz) returns void
language plpgsql set search_path = public, pg_temp as $$
declare
  last bigint;
  gap file_gap;
begin
  select last_file_seq into last from usage_source where id = source;
  if arrived > last + 1 then
    insert into file_gap (tenant_id, source_id, from_seq, to_seq, opened_at)
    values (current_setting('app.tenant_id')::uuid, source, last + 1, arrived - 1, now_is);
  elsif arrived <= last then
    delete from file_gap g
     where g.source_id = source and arrived between g.from_seq and g.to_seq
    returning * into gap;
    insert into file_gap (tenant_id, source_id, from_seq, to_seq, opened_at)
    select gap.tenant_id, source, part.from_seq, part.to_seq, gap.opened_at
      from (values (gap.from_seq, arrived - 1), (arrived + 1, gap.to_seq)) as part (from_seq, to_seq)
     where part.from_seq <= part.to_seq;
  end if;
  update usage_source
     set last_file_seq = greatest(last, arrived), last_file_at = now_is
   where id = source;
end
$$;

create function verify_files() returns table (file_id uuid, fault text)
language sql stable set search_path = public, pg_temp as $$
  select f.id, 'the accepted records are not the count of the file'
    from usage_file f
    left join (select r.file_id, count(*) as records from usage_record r group by 1) r
      on r.file_id = f.id
   where f.accepted_count <> coalesce(r.records, 0)
  union all
  select f.id, 'the records in suspense are not the count of the file'
    from usage_file f
    left join (
      select s.file_id, count(*) as records from suspense_record s
       where s.state <> 'REPROCESSED' group by 1) s on s.file_id = f.id
   where f.suspended_count <> coalesce(s.records, 0)
$$;

select enable_tenant_rls('usage_source');
select enable_tenant_rls('usage_file');
select enable_tenant_rls('file_gap');
select enable_tenant_rls('usage_record');
select enable_tenant_rls('suspense_discard_request');
select enable_tenant_rls('suspense_record');
select enable_tenant_rls('usage_day');
select enable_tenant_rls('mapped_line');
select enable_tenant_rls('identifier_map');

grant select, insert, update on usage_source, usage_file, usage_day, mapped_line to mediation_app;
grant select, insert, update (state, decided_by, decided_at) on suspense_discard_request
  to mediation_app;
grant select, insert, update (state, reason, fix, counted_day, attempts, next_try_at,
  discard_request_id, decided_by) on suspense_record to mediation_app;
grant select, insert on usage_record to mediation_app;
grant select, insert, delete on file_gap to mediation_app;
grant select, insert, update, delete on identifier_map to mediation_app;
