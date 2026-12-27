create table cap_policy (
  tenant_id uuid not null,
  code varchar(30) not null check (code ~ '^[A-Z][A-Z0-9-]*$'),
  rating_groups int[] not null check (cardinality(rating_groups) > 0),
  default_amount numeric(19, 6) not null check (default_amount > 0),
  warn_ratio numeric(4, 3) not null check (warn_ratio > 0 and warn_ratio < 1),
  extra_notice_amount numeric(19, 6) not null,
  created_at timestamptz not null default now(),
  primary key (tenant_id, code),
  check (extra_notice_amount > default_amount)
);

alter table bucket
  add column warn_ratio numeric(4, 3),
  add column extra_notice_amount numeric(19, 6),
  add constraint bucket_cap_terms check (
    kind <> 'CAP' or (warn_ratio is not null and extra_notice_amount is not null));

create table bucket_threshold (
  tenant_id uuid not null,
  bucket_id uuid not null,
  ratio numeric(12, 3) not null check (ratio > 0),
  crossed_at timestamptz not null,
  primary key (tenant_id, bucket_id, ratio),
  foreign key (tenant_id, bucket_id) references bucket (tenant_id, id)
);

create table cap_consent (
  tenant_id uuid not null,
  account_id uuid not null,
  bucket_id uuid not null,
  lifted_by varchar(80) not null,
  channel varchar(9) not null check (channel in ('STAFF', 'SELF_CARE')),
  text_version varchar(40) not null,
  at timestamptz not null,
  primary key (tenant_id, bucket_id),
  foreign key (tenant_id, account_id) references charging_account (tenant_id, id),
  foreign key (tenant_id, bucket_id) references bucket (tenant_id, id)
);

create index cap_consent_of_account on cap_consent (tenant_id, account_id);
create index unfunded_usage_day on unfunded_usage (tenant_id, at, id);

select enable_tenant_rls('cap_policy');
select enable_tenant_rls('bucket_threshold');
select enable_tenant_rls('cap_consent');

grant select, insert on cap_policy to charging_app;
grant select, insert on bucket_threshold to charging_app;
grant select, insert on cap_consent to charging_app;

create function send_events(events jsonb) returns void
language sql set search_path = public, pg_temp
set plan_cache_mode = force_generic_plan as $$
  insert into outbox_event (event_id, tenant_id, destination, target, event_key, type,
    schema_version, payload, created_at, headers)
  select e.id, current_setting('app.tenant_id')::uuid, e.destination, e.target, e.key, e.type,
    e.version, e.payload, e.at, e.headers
    from jsonb_to_recordset(events) as e (
      id uuid, destination text, target text, key text, type text, version int, payload jsonb,
      at timestamptz, headers jsonb)
$$;

create function record_crossings(crossings jsonb) returns text[]
language plpgsql set search_path = public, pg_temp
set plan_cache_mode = force_generic_plan as $$
declare
  kinds text[];
  events jsonb;
begin
  with made as (
    insert into bucket_threshold (tenant_id, bucket_id, ratio, crossed_at)
    select current_setting('app.tenant_id')::uuid, c."bucketId", c.ratio, c.at
      from jsonb_to_recordset(crossings) as c ("bucketId" uuid, ratio numeric, at timestamptz)
    on conflict do nothing
    returning bucket_id, ratio
  )
  select coalesce(array_agg(c.kind), '{}'),
         coalesce(jsonb_agg(c.event) filter (where c.event is not null), '[]')
    into kinds, events
    from jsonb_to_recordset(crossings) as c (
           "bucketId" uuid, ratio numeric, kind text, event jsonb)
    join made on made.bucket_id = c."bucketId" and made.ratio = c.ratio;
  perform send_events(events);
  return kinds;
end
$$;

drop function record_unfunded(jsonb);

create function record_unfunded(unfunded jsonb) returns uuid[]
language plpgsql set search_path = public, pg_temp
set plan_cache_mode = force_generic_plan as $$
declare
  made uuid[];
begin
  with kept as (
    insert into unfunded_usage (id, tenant_id, reason, session_id, match_id, account_id,
      subscriber_token, rating_group, units, value_at_list, source_ref, at)
    select u.id, current_setting('app.tenant_id')::uuid, u.reason, u."sessionId", u."matchId",
      u."accountId", decode(u."subscriberToken", 'hex'), u."ratingGroup", u.units,
      u."valueAtList", u."sourceRef", u.at
    from jsonb_to_recordset(unfunded) as u (
      id uuid, reason text, "sessionId" uuid, "matchId" uuid, "accountId" uuid,
      "subscriberToken" text, "ratingGroup" int, units numeric, "valueAtList" numeric,
      "sourceRef" text, at timestamptz)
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

create or replace function session_scene(asked jsonb, now_is timestamptz) returns jsonb
language plpgsql set search_path = public, pg_temp
set plan_cache_mode = force_generic_plan as $$
declare
  asked_session uuid := asked ->> 'session';
  asked_line uuid := asked ->> 'line';
  asked_subscriber text := asked ->> 'subscriber';
  asked_access text := asked ->> 'access';
  asked_id text := asked ->> 'chargingId';
  asked_kind text := asked ->> 'kind';
  asked_groups int[] := array(select jsonb_array_elements_text(asked -> 'groups')::int);
  asked_from timestamptz := asked ->> 'from';
  asked_to timestamptz := asked ->> 'to';
  is_record boolean := asked ->> 'record';
  known charging_session;
  known_id text;
  line charged_subscription;
  account charging_account;
  owner uuid;
  first_key bytea;
  asked_sent timestamptz := asked -> 'identity' ->> 'sentAt';
  asked_proof bytea := decode(asked -> 'identity' ->> 'proof', 'hex');
  retries_since timestamptz :=
    now_is - case when asked ->> 'kind' = 'EVENT' then interval '1 minute'
                  else interval '10 minutes' end;
  since timestamptz;
  pinned int[];
  earlier jsonb := '[]';
  candidates jsonb := '[]';
  id_used boolean := false;
begin
  perform set_config('lock_timeout', '250ms', true);

  select * into known from charging_session where id = asked_session;
  if found then
    select * into line from charged_subscription where id = known.subscription_id;
  elsif asked_line is not null then
    select * into line from charged_subscription where id = asked_line;
  else
    select * into line from charged_subscription
     where (supi = asked_subscriber or access_ref = asked_access) and state <> 'TERMINATED';
    if not found and (asked ->> 'alsoEnded')::boolean then
      select l.* into line
        from charged_subscription l
       cross join lateral (
             select max((i ->> 'to')::timestamptz) as at from jsonb_array_elements(l.items) i) ended
       where (l.supi = asked_subscriber or l.access_ref = asked_access)
         and l.state = 'TERMINATED' and ended.at > now_is - interval '90 days'
       order by ended.at desc, l.id
       limit 1;
    end if;
  end if;
  if line.id is null then
    return '{"openSessions": 0, "chargingIdUsed": false}';
  end if;

  select * into account from charging_account where id = line.account_id for update;
  select * into known from charging_session where id = asked_session;
  owner := coalesce(known.subscription_id, line.id);
  select * into line from charged_subscription where id = owner;
  if line.account_id <> account.id then
    raise exception 'the session belongs to another account now' using errcode = '55P03';
  end if;

  if known.id is null and asked_kind in ('CREATE', 'EVENT') then
    first_key := sha256(decode(asked -> 'identity' ->> 'key', 'hex') || uuid_send(line.id));
    select coalesce(jsonb_agg(jsonb_build_object(
             'untouched', f.last_seq = f.seq and f.state in ('OPEN', 'ABORTED'), 'sentAt', f.sent_at, 'proof', encode(f.retry_proof, 'hex'),
             'repeated', f.sent_again, 'openedAt', f.opened_at, 'verdict', f.body)), '[]')
      into earlier
      from (
        select e.*, o.seq, o.body
          from (
            (select s.id, s.sent_at, s.retry_proof, s.sent_again, s.opened_at,
                    s.last_seq, s.state
               from charging_session s
              where s.initial_key = first_key and s.sent_at = asked_sent
              order by s.opened_at desc
              limit 20)
            union
            (select s.id, s.sent_at, s.retry_proof, s.sent_again, s.opened_at,
                    s.last_seq, s.state
               from charging_session s
              where s.initial_key = first_key and s.opened_at >= retries_since
                and asked_id is not null
                and (asked_kind = 'CREATE' or s.retry_proof = asked_proof)
              order by s.opened_at desc
              limit 20)) e
          join charging_operation o on o.session_id = e.id and o.kind = asked_kind) f;
  end if;

  if known.id is null and asked_kind = 'CREATE' then
    id_used := exists (
      select from usage_match m
       where m.subscription_id = line.id and m.charging_id = asked_id and m.kind = 'SESSION'
         and m.live_session_id is not null and m.to_at > now_is - interval '7 days');
  end if;

  known_id := case when known.id is null then asked_id else known.charging_id end;
  pinned := array(
    select m.rating_group from usage_match m
     where m.live_session_id = known.id and m.kind = 'SESSION');
  if asked_kind = 'EVENT' then
    select coalesce(jsonb_agg(match_row(near.m)), '[]') into candidates
      from (
        select e as m from usage_match e
         where e.kind = 'EVENT' and e.subscription_id = line.id
           and e.rating_group = any(asked_groups)
           and e.from_at between asked_from - interval '24 hours' and asked_to + interval '24 hours'
           and (e.charging_id = asked_id
             or (e.charging_id is null or asked_id is null)
                and e.from_at between asked_from - interval '1 minute'
                                  and asked_to + interval '1 minute')
           and case when is_record then not e.final_record and e.files_expected
                    else e.live_session_id is null end
         order by greatest(e.from_at - asked_from, asked_from - e.from_at), e.id
         limit 100) near;
  elsif not asked_groups <@ pinned then
    since := least(asked_from, known.known_since) - interval '24 hours';
    select coalesce(jsonb_agg(match_row(near.m)), '[]') into candidates
      from (
        select f as m from usage_match f
         where f.subscription_id = line.id and f.charging_id = known_id
           and f.rating_group = any(asked_groups) and f.kind = 'SESSION'
           and f.to_at >= since and f.files_expected
           and (is_record or f.live_session_id is null)
         order by greatest(f.from_at - asked_from, asked_from - f.from_at), f.id
         limit 100) near;
  end if;

  return jsonb_build_object(
    'account', jsonb_build_object(
      'id', account.id, 'customerId', account.customer_id, 'kind', account.kind,
      'currency', account.currency, 'zone', account.zone, 'cycleDay', account.cycle_day,
      'nextCycleDay', account.next_cycle_day, 'nextCycleFrom', account.next_cycle_from,
      'cycleFrom', account.cycle_from, 'creditLimit', account.credit_limit::text,
      'sourceVersion', account.source_version, 'renewAt', account.renew_at,
      'txid', pg_current_xact_id()::text::bigint),
    'openSessions', account.open_sessions,
    'line', jsonb_build_object(
      'id', line.id, 'ended', line.state = 'TERMINATED',
      'named', coalesce(line.supi = asked_subscriber, line.access_ref = asked_access, false),
      'barred', line.suspended or line.restriction <> 'NONE', 'items', line.items),
    'session', case when known.id is not null then jsonb_build_object(
      'id', known.id, 'clientId', known.client_id, 'chargingId', known.charging_id,
      'state', known.state, 'lastSequence', known.last_seq, 'notifyUri', known.notify_uri,
      'anomalies', to_jsonb(known.anomalies), 'knownSince', known.known_since,
      'openedAt', known.opened_at, 'lastRequestAt', known.last_request_at,
      'expiresAt', known.expires_at, 'closedAt', known.closed_at) end,
    'operation', (
      select jsonb_build_object(
               'kind', o.kind, 'content', encode(o.content_hash, 'hex'), 'verdict', o.body)
        from charging_operation o
       where o.session_id = known.id and o.seq = (asked ->> 'sequence')::bigint
       limit 1),
    'buckets', (
      select coalesce(jsonb_agg(jsonb_build_object(
               'id', b.id, 'accountId', b.account_id, 'subscriptionId', b.subscription_id,
               'kind', b.kind, 'unit', b.unit, 'liftedAt', b.lifted_at,
               'ratingGroups', to_jsonb(b.rating_groups), 'granted', b.granted::text,
               'used', b.used::text, 'reserved', b.reserved::text, 'priority', b.priority,
               'validFrom', b.valid_from, 'validTo', b.valid_to, 'source', b.source,
               'sourceRef', b.source_ref, 'warnRatio', b.warn_ratio::text,
               'extraNoticeAmount', b.extra_notice_amount::text)), '[]')
        from bucket b
       where b.account_id = account.id and b.valid_to > least(asked_from, now_is)
         and b.valid_from < b.valid_to
         and b.rating_groups && asked_groups
         and (b.subscription_id is null or b.subscription_id = line.id)),
    'policies', (
      select coalesce(jsonb_agg(jsonb_build_object(
               'code', p.code, 'ratingGroups', to_jsonb(p.rating_groups),
               'defaultAmount', p.default_amount::text, 'warnRatio', p.warn_ratio::text,
               'extraNoticeAmount', p.extra_notice_amount::text) order by p.code), '[]')
        from cap_policy p),
    'held', (
      select coalesce(jsonb_agg(jsonb_build_object(
               'id', r.id, 'ratingGroup', r.rating_group, 'bucketId', r.bucket_id,
               'amount', (r.units + r.money)::text) order by r.id), '[]')
        from reservation r
       where r.session_id = known.id and r.state = 'ACTIVE'),
    'known', (
      select coalesce(jsonb_agg(jsonb_build_object(
               'ratingGroup', c.rating_group, 'sequence', c.local_seq)), '[]')
        from usage_container c
        join jsonb_to_recordset(asked -> 'containers') as a ("ratingGroup" int, sequence bigint)
          on a."ratingGroup" = c.rating_group and a.sequence = c.local_seq
       where c.session_id = known.id),
    'matches', (
      select coalesce(jsonb_agg(match_row(m)), '[]')
        from usage_match m
       where m.live_session_id = known.id and m.kind = 'SESSION'),
    'candidates', candidates,
    'earlier', earlier,
    'chargingIdUsed', id_used);
end
$$;
