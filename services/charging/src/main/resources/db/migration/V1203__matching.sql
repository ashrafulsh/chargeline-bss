alter table charging_session
  add column sent_at timestamptz,
  add column retry_proof bytea,
  add column sent_again boolean;

create index charging_session_sent on charging_session (tenant_id, initial_key, sent_at);

create index usage_match_events on usage_match (tenant_id, subscription_id, rating_group, from_at)
  where kind = 'EVENT';

drop function session_scene(
  uuid, text, text, boolean, bigint, int[], jsonb, timestamptz, timestamptz);

create function match_row(m usage_match) returns jsonb
language sql stable set search_path = public, pg_temp
set plan_cache_mode = force_generic_plan as $$
  select jsonb_build_object(
    'id', m.id, 'kind', m.kind, 'ratingGroup', m.rating_group, 'chargingId', m.charging_id,
    'liveSession', m.live_session_id, 'openedAt', m.opened_at, 'filesExpected', m.files_expected,
    'timeKnown', m.time_known, 'fromAt', m.from_at, 'toAt', m.to_at, 'endedAt', m.ended_at,
    'finalRecord', m.final_record, 'onlineUnits', m.online_units, 'recordUnits', m.record_units,
    'bookedUnits', m.booked_units,
    'counters', (
      select coalesce(jsonb_object_agg(c.price_ref, c.units), '{}')
        from rating_counter c
       where c.match_id = m.id))
$$;

create function session_scene(asked jsonb, now_is timestamptz) returns jsonb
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
               'sourceRef', b.source_ref)), '[]')
        from bucket b
       where b.account_id = account.id and b.valid_to > least(asked_from, now_is)
         and b.valid_from < b.valid_to
         and b.rating_groups && asked_groups
         and (b.subscription_id is null or b.subscription_id = line.id)),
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
      retry_proof, sent_again)
    select n.id, asker, (outcome ->> 'accountId')::uuid, (outcome ->> 'subscriptionId')::uuid,
      n."clientId", n."chargingId", n.state, n."lastSequence", n."notifyUri", n.anomalies,
      n."knownSince", n."openedAt", n."lastRequestAt", n."expiresAt", n."closedAt",
      sha256(decode(first.key, 'hex') || uuid_send((outcome ->> 'subscriptionId')::uuid)),
      first."sentAt", decode(first.proof, 'hex'), first.repeated
    from jsonb_to_record(outcome -> 'session') as n (
      id uuid, "clientId" text, "chargingId" text, state text, "lastSequence" bigint,
      "notifyUri" text, anomalies text[], "knownSince" timestamptz, "openedAt" timestamptz,
      "lastRequestAt" timestamptz, "expiresAt" timestamptz, "closedAt" timestamptz)
    cross join jsonb_to_record(coalesce(nullif(outcome -> 'identity', 'null'), '{}')) as first (
      key text, "sentAt" timestamptz, proof text, repeated boolean)
    on conflict (tenant_id, id) do update
      set state = excluded.state, last_seq = excluded.last_seq, notify_uri = excluded.notify_uri,
          anomalies = excluded.anomalies, last_request_at = excluded.last_request_at,
          expires_at = excluded.expires_at, closed_at = excluded.closed_at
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
