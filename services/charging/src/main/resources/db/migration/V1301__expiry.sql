alter table charging_session add column abort_reason varchar(30);

create table session_notice (
  id uuid not null,
  tenant_id uuid not null,
  session_id uuid not null,
  kind varchar(15) not null check (kind in ('REAUTHORIZATION', 'ABORT_CHARGING')),
  reason varchar(30) not null,
  asked_at timestamptz not null,
  state varchar(10) not null default 'WAITING'
    check (state in ('WAITING', 'TOLD', 'UNKNOWN', 'REFUSED', 'UNHEARD', 'NEEDLESS')),
  tries int not null default 0 check (tries >= 0),
  last_try_at timestamptz,
  last_status int,
  primary key (tenant_id, id),
  foreign key (tenant_id, session_id) references charging_session (tenant_id, id)
) with (fillfactor = 80);

create index session_notice_of_session on session_notice (tenant_id, session_id, asked_at, id);

select enable_tenant_rls('session_notice');

grant select, insert, update (state, tries, last_try_at, last_status) on session_notice to charging_app;

create function line_state(line charged_subscription) returns jsonb
language sql stable set search_path = public, pg_temp as $$
  select case when line.id is not null then jsonb_build_object(
    'ended', line.state = 'TERMINATED',
    'barred', line.suspended or line.restriction <> 'NONE', 'items', line.items) end
$$;

create function session_end(asked uuid, new_state text, why text, now_is timestamptz) returns jsonb
language plpgsql set search_path = public, pg_temp set timezone = 'UTC'
set plan_cache_mode = force_generic_plan as $$
declare
  account charging_account;
  known charging_session;
  freed jsonb;
begin
  perform set_config('lock_timeout', '250ms', true);

  select a.* into account
    from charging_account a
   where a.id = (select s.account_id from charging_session s where s.id = asked)
     for update;
  select * into known from charging_session where id = asked;
  if known.id is null or known.state <> 'OPEN'
     or (new_state = 'EXPIRED' and known.expires_at > now_is) then
    return null;
  end if;

  with ended as (
    update reservation set state = 'RELEASED'
     where session_id = asked and state = 'ACTIVE'
    returning id, rating_group, bucket_id, units, money
  )
  select coalesce(jsonb_agg(jsonb_build_object(
           'id', id, 'ratingGroup', rating_group, 'bucketId', bucket_id, 'units', units::text,
           'money', money::text) order by rating_group, id), '[]')
    into freed
    from ended;

  if jsonb_array_length(freed) > 0 then
    perform move_buckets((
      select jsonb_agg(jsonb_build_object(
               'bucketId', f ->> 'bucketId',
               'kind', case new_state when 'EXPIRED' then 'EXPIRY' else 'RELEASE' end,
               'granted', 0, 'used', 0,
               'reserved', -((f ->> 'units')::numeric + (f ->> 'money')::numeric),
               'refType', 'RESERVATION', 'refId', f ->> 'id'))
        from jsonb_array_elements(freed) as f));
  end if;

  update charging_session
     set state = new_state, closed_at = now_is, abort_reason = why
   where id = asked;
  update charging_account set open_sessions = open_sessions - 1 where id = account.id;

  return jsonb_build_object(
    'accountId', account.id, 'customerId', account.customer_id,
    'subscriptionId', known.subscription_id, 'sessionId', known.id,
    'chargingId', known.charging_id, 'openedAt', known.opened_at,
    'lastRequestAt', known.last_request_at, 'expiredAt', now_is, 'currency', account.currency,
    'released', (
      select coalesce(jsonb_agg(jsonb_build_object(
               'ratingGroup', g.rating_group, 'units', g.units::text, 'money', g.money::text)
               order by g.rating_group), '[]')
        from (
          select (f ->> 'ratingGroup')::int as rating_group,
                 sum((f ->> 'units')::numeric) as units, sum((f ->> 'money')::numeric) as money
            from jsonb_array_elements(freed) as f
           group by 1) g));
end
$$;

create or replace function session_write(outcome jsonb) returns void
language plpgsql set search_path = public, pg_temp
set plan_cache_mode = force_generic_plan as $$
declare
  asker uuid := current_setting('app.tenant_id')::uuid;
  stopped uuid;
begin
  if jsonb_typeof(outcome -> 'session') = 'object' then
    insert into charging_session as s (id, tenant_id, account_id, subscription_id, client_id,
      charging_id, state, last_seq, notify_uri, anomalies, known_since, opened_at, last_request_at,
      expires_at, closed_at, initial_key, sent_at,
      retry_proof, sent_again, abort_reason)
    select n.id, asker, (outcome ->> 'accountId')::uuid, (outcome ->> 'subscriptionId')::uuid,
      n."clientId", n."chargingId", n.state, n."lastSequence", n."notifyUri", n.anomalies,
      n."knownSince", n."openedAt", n."lastRequestAt", n."expiresAt", n."closedAt",
      sha256(decode(first.key, 'hex') || uuid_send((outcome ->> 'subscriptionId')::uuid)),
      first."sentAt", decode(first.proof, 'hex'), first.repeated,
      outcome ->> 'abortReason'
    from jsonb_to_record(outcome -> 'session') as n (
      id uuid, "clientId" text, "chargingId" text, state text, "lastSequence" bigint,
      "notifyUri" text, anomalies text[], "knownSince" timestamptz, "openedAt" timestamptz,
      "lastRequestAt" timestamptz, "expiresAt" timestamptz, "closedAt" timestamptz)
    cross join jsonb_to_record(coalesce(nullif(outcome -> 'identity', 'null'), '{}')) as first (
      key text, "sentAt" timestamptz, proof text, repeated boolean)
    on conflict (tenant_id, id) do update
      set state = excluded.state, last_seq = excluded.last_seq, notify_uri = excluded.notify_uri,
          anomalies = excluded.anomalies, last_request_at = excluded.last_request_at,
          expires_at = excluded.expires_at, closed_at = excluded.closed_at,
          abort_reason = coalesce(s.abort_reason, excluded.abort_reason)
      where s.account_id = excluded.account_id and s.client_id = excluded.client_id;
    if not found then
      raise exception 'this session was opened for another account' using errcode = '55P03';
    end if;
  end if;

  if (outcome ->> 'opened')::int <> 0 then
    update charging_account set open_sessions = open_sessions + (outcome ->> 'opened')::int
     where id = (outcome ->> 'accountId')::uuid;
  end if;

  if jsonb_array_length(outcome -> 'ended') > 0 then
    update reservation r set state = e.state
      from jsonb_to_recordset(outcome -> 'ended') as e (id uuid, state text)
     where r.session_id = (outcome -> 'session' ->> 'id')::uuid and r.id = e.id
       and r.state = 'ACTIVE';
  end if;

  if jsonb_array_length(outcome -> 'reserved') > 0 then
    insert into reservation
      (id, tenant_id, session_id, rating_group, bucket_id, units, money, price_ref)
    select n.id, asker, (outcome -> 'session' ->> 'id')::uuid, n."ratingGroup", n."bucketId",
           n.units, n.money, n."priceRef"
      from jsonb_to_recordset(outcome -> 'reserved') as n (
        id uuid, "ratingGroup" int, "bucketId" uuid, units numeric, money numeric, "priceRef" uuid);
  end if;

  if jsonb_array_length(outcome -> 'movements') > 0 then
    select stops_at_its_limit into stopped from move_buckets(outcome -> 'movements');
    if stopped is not null then
      raise exception 'the limit % has no room for this reservation', stopped;
    end if;
  end if;

  if jsonb_array_length(outcome -> 'matches') > 0 then
    insert into usage_match as m (id, tenant_id, kind, subscription_id, charging_id, rating_group,
      live_session_id, opened_at, files_expected, time_known, from_at, to_at, ended_at,
      final_record, online_units, record_units, booked_units)
    select n.id, asker, n.kind, (outcome ->> 'subscriptionId')::uuid, n."chargingId",
      n."ratingGroup", n."liveSession", n."openedAt", n."filesExpected", n."timeKnown",
      n."fromAt", n."toAt", n."endedAt", n."finalRecord", n."onlineUnits", n."recordUnits",
      n."bookedUnits"
    from jsonb_to_recordset(outcome -> 'matches') as n (
      id uuid, kind text, "chargingId" text, "ratingGroup" int, "liveSession" uuid,
      "openedAt" timestamptz, "filesExpected" boolean, "timeKnown" boolean, "fromAt" timestamptz,
      "toAt" timestamptz, "endedAt" timestamptz, "finalRecord" boolean, "onlineUnits" bigint,
      "recordUnits" bigint, "bookedUnits" bigint)
    on conflict (tenant_id, id) do update
      set live_session_id = excluded.live_session_id, opened_at = excluded.opened_at,
          from_at = excluded.from_at, to_at = excluded.to_at, ended_at = excluded.ended_at,
          final_record = excluded.final_record, online_units = excluded.online_units,
          record_units = excluded.record_units, booked_units = excluded.booked_units;

    insert into rating_counter as c (match_id, tenant_id, price_ref, units)
    select (n ->> 'id')::uuid, asker, counted.key::uuid, counted.value::bigint
      from jsonb_array_elements(outcome -> 'matches') as n
     cross join lateral jsonb_each_text(n -> 'counters') as counted
    on conflict (tenant_id, match_id, price_ref) do update
      set units = excluded.units where c.units <> excluded.units;
  end if;

  if jsonb_array_length(outcome -> 'containers') > 0 then
    insert into usage_container (session_id, tenant_id, rating_group, local_seq)
    select (outcome -> 'session' ->> 'id')::uuid, asker, n."ratingGroup", n.sequence
      from jsonb_to_recordset(outcome -> 'containers') as n ("ratingGroup" int, sequence bigint);
  end if;

  if jsonb_array_length(outcome -> 'charges') > 0 then
    perform record_charges(outcome -> 'charges');
  end if;

  if jsonb_array_length(outcome -> 'unfunded') > 0 then
    perform record_unfunded(outcome -> 'unfunded');
  end if;

  if jsonb_typeof(outcome -> 'operation') = 'object' then
    insert into charging_operation (session_id, tenant_id, seq, kind, content_hash, status, body, at)
    select (outcome -> 'session' ->> 'id')::uuid, asker, n.sequence, n.kind,
           decode(n.content, 'hex'), n.status, n.verdict, n.at
      from jsonb_to_record(outcome -> 'operation') as n (
        sequence bigint, kind text, content text, status int, verdict jsonb, at timestamptz);
  end if;

  insert into outbox_event (event_id, tenant_id, destination, target, event_key, type,
    schema_version, payload, created_at, headers)
  select e.id, asker, e.destination, e.target, e.key, e.type, e.version, e.payload, e.at, e.headers
    from jsonb_to_recordset(outcome -> 'events') as e (
      id uuid, destination text, target text, key text, type text, version int, payload jsonb,
      at timestamptz, headers jsonb);
end
$$;
