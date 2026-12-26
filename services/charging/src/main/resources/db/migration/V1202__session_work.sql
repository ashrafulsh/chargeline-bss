create function move_buckets(movements jsonb, out moved int, out stops_at_its_limit uuid)
language sql set search_path = public, pg_temp
set plan_cache_mode = force_generic_plan as $$
  with booked as (
    insert into balance_entry
      (tenant_id, bucket_id, kind, d_granted, d_used, d_reserved, ref_type, ref_id)
    select current_setting('app.tenant_id')::uuid, m."bucketId", m.kind, m.granted, m.used,
           m.reserved, m."refType", m."refId"
      from jsonb_to_recordset(movements) as m (
        "bucketId" uuid, kind text, granted numeric, used numeric, reserved numeric,
        "refType" text, "refId" text)
    on conflict do nothing
    returning bucket_id, d_granted, d_used, d_reserved
  ), sums as (
    select bucket_id, sum(d_granted) as granted, sum(d_used) as used, sum(d_reserved) as reserved
      from booked
     group by bucket_id
  ), changed as (
    update bucket b
       set granted = b.granted + s.granted, used = b.used + s.used,
           reserved = b.reserved + s.reserved
      from sums s
     where b.id = s.bucket_id
    returning b.id,
      (b.role = 'LIMIT' and b.lifted_at is null and s.reserved > 0
        and b.granted - b.used - b.reserved < 0) as stops
  )
  select count(*)::int, (array_agg(id) filter (where stops))[1] from changed
$$;

create function record_charges(charges jsonb) returns void
language sql set search_path = public, pg_temp
set plan_cache_mode = force_generic_plan as $$
  insert into charge (id, tenant_id, source, source_ref, match_id, rating_version, account_id,
    subscription_id, rating_group, event_start, event_end, units, allowance_units, money_units,
    billed_units, net, tax, gross, currency, offering_version_id, tax_category, period_start,
    explanation, reverses)
  select c.id, current_setting('app.tenant_id')::uuid, c.source, c."sourceRef", c."matchId",
    c."ratingVersion", c."accountId", c."subscriptionId", c."ratingGroup", c."eventStart",
    c."eventEnd", c.units, c."allowanceUnits", c."moneyUnits", c."billedUnits", c.net, c.tax,
    c.gross, c.currency, c."offeringVersionId", c."taxCategory", c."periodStart", c.explanation,
    c.reverses
  from jsonb_to_recordset(charges) as c (
    id uuid, source text, "sourceRef" text, "matchId" uuid, "ratingVersion" int, "accountId" uuid,
    "subscriptionId" uuid, "ratingGroup" int, "eventStart" timestamptz, "eventEnd" timestamptz,
    units numeric, "allowanceUnits" numeric, "moneyUnits" numeric, "billedUnits" numeric,
    net numeric, tax numeric, gross numeric, currency text, "offeringVersionId" uuid,
    "taxCategory" text, "periodStart" date, explanation jsonb, reverses uuid)
$$;

create function record_unfunded(unfunded jsonb) returns void
language sql set search_path = public, pg_temp
set plan_cache_mode = force_generic_plan as $$
  insert into unfunded_usage (id, tenant_id, reason, session_id, match_id, account_id,
    subscriber_token, rating_group, units, value_at_list, source_ref, at)
  select u.id, current_setting('app.tenant_id')::uuid, u.reason, u."sessionId", u."matchId",
    u."accountId", decode(u."subscriberToken", 'hex'), u."ratingGroup", u.units, u."valueAtList",
    u."sourceRef", u.at
  from jsonb_to_recordset(unfunded) as u (
    id uuid, reason text, "sessionId" uuid, "matchId" uuid, "accountId" uuid,
    "subscriberToken" text, "ratingGroup" int, units numeric, "valueAtList" numeric,
    "sourceRef" text, at timestamptz)
  on conflict do nothing
$$;

create function session_scene(
  asked_session uuid,
  asked_subscriber text,
  asked_access text,
  also_ended boolean,
  asked_seq bigint,
  asked_groups int[],
  asked_containers jsonb,
  since timestamptz,
  now_is timestamptz
) returns jsonb
language plpgsql set search_path = public, pg_temp
set plan_cache_mode = force_generic_plan as $$
declare
  known charging_session;
  line charged_subscription;
  account charging_account;
  owner uuid;
begin
  perform set_config('lock_timeout', '250ms', true);

  select * into known from charging_session where id = asked_session;
  if found then
    select * into line from charged_subscription where id = known.subscription_id;
  else
    select * into line from charged_subscription
     where (supi = asked_subscriber or access_ref = asked_access) and state <> 'TERMINATED';
    if not found and also_ended then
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
    return '{"openSessions": 0}';
  end if;

  select * into account from charging_account where id = line.account_id for update;
  select * into known from charging_session where id = asked_session;
  owner := coalesce(known.subscription_id, line.id);
  select * into line from charged_subscription where id = owner;
  if line.account_id <> account.id then
    raise exception 'the session belongs to another account now' using errcode = '55P03';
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
       where o.session_id = known.id and o.seq = asked_seq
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
       where b.account_id = account.id and b.valid_to > since and b.valid_from < b.valid_to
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
        join jsonb_to_recordset(asked_containers) as a ("ratingGroup" int, sequence bigint)
          on a."ratingGroup" = c.rating_group and a.sequence = c.local_seq
       where c.session_id = known.id),
    'matches', (
      select coalesce(jsonb_agg(jsonb_build_object(
               'id', m.id, 'ratingGroup', m.rating_group, 'chargingId', m.charging_id,
               'openedAt', m.opened_at, 'filesExpected', m.files_expected, 'fromAt', m.from_at,
               'toAt', m.to_at, 'endedAt', m.ended_at, 'onlineUnits', m.online_units,
               'recordUnits', m.record_units, 'bookedUnits', m.booked_units,
               'counters', (
                 select coalesce(jsonb_object_agg(c.price_ref, c.units), '{}')
                   from rating_counter c
                  where c.match_id = m.id))), '[]')
        from usage_match m
       where m.live_session_id = known.id and m.kind = 'SESSION'));
end
$$;

create function session_write(outcome jsonb) returns void
language plpgsql set search_path = public, pg_temp
set plan_cache_mode = force_generic_plan as $$
declare
  asker uuid := current_setting('app.tenant_id')::uuid;
  stopped uuid;
begin
  insert into charging_session as s (id, tenant_id, account_id, subscription_id, client_id,
    charging_id, state, last_seq, notify_uri, anomalies, known_since, opened_at, last_request_at,
    expires_at, closed_at)
  select n.id, asker, (outcome ->> 'accountId')::uuid, (outcome ->> 'subscriptionId')::uuid,
    n."clientId", n."chargingId", n.state, n."lastSequence", n."notifyUri", n.anomalies,
    n."knownSince", n."openedAt", n."lastRequestAt", n."expiresAt", n."closedAt"
  from jsonb_to_record(outcome -> 'session') as n (
    id uuid, "clientId" text, "chargingId" text, state text, "lastSequence" bigint,
    "notifyUri" text, anomalies text[], "knownSince" timestamptz, "openedAt" timestamptz,
    "lastRequestAt" timestamptz, "expiresAt" timestamptz, "closedAt" timestamptz)
  on conflict (tenant_id, id) do update
    set state = excluded.state, last_seq = excluded.last_seq, notify_uri = excluded.notify_uri,
        anomalies = excluded.anomalies, last_request_at = excluded.last_request_at,
        expires_at = excluded.expires_at, closed_at = excluded.closed_at
    where s.account_id = excluded.account_id and s.client_id = excluded.client_id;
  if not found then
    raise exception 'this session was opened for another account' using errcode = '55P03';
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
      live_session_id, opened_at, files_expected, from_at, to_at, ended_at, online_units,
      record_units, booked_units)
    select n.id, asker, 'SESSION', (outcome ->> 'subscriptionId')::uuid, n."chargingId",
      n."ratingGroup", (outcome -> 'session' ->> 'id')::uuid, n."openedAt", n."filesExpected",
      n."fromAt", n."toAt", n."endedAt", n."onlineUnits", n."recordUnits", n."bookedUnits"
    from jsonb_to_recordset(outcome -> 'matches') as n (
      id uuid, "chargingId" text, "ratingGroup" int, "openedAt" timestamptz,
      "filesExpected" boolean, "fromAt" timestamptz, "toAt" timestamptz, "endedAt" timestamptz,
      "onlineUnits" bigint, "recordUnits" bigint, "bookedUnits" bigint)
    on conflict (tenant_id, id) do update
      set from_at = excluded.from_at, to_at = excluded.to_at, ended_at = excluded.ended_at,
          online_units = excluded.online_units, booked_units = excluded.booked_units;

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
