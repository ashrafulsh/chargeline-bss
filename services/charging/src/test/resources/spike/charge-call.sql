create function charge_call(
  p_tenant uuid,
  p_account uuid,
  p_session uuid,
  p_seq bigint,
  p_kind text,
  p_content bytea,
  p_used bigint,
  p_asked bigint,
  p_now timestamptz,
  p_charge uuid,
  p_partition int
) returns bigint language plpgsql as $$
declare
  answered record;
  part record;
  open_units bigint := p_used;
  missing bigint := case when p_kind = 'RELEASE' then 0 else p_asked end;
  granted_units bigint := 0;
  units_now bigint;
begin
  perform set_config('app.tenant_id', p_tenant::text, true);

  perform from charging_account where tenant_id = p_tenant and id = p_account for update;
  if not found then
    raise exception 'no account %', p_account;
  end if;

  select (body ->> 'granted')::bigint as units, content_hash into answered
  from charging_operation
  where tenant_id = p_tenant and session_id = p_session and seq = p_seq and kind = p_kind;
  if found then
    if answered.content_hash <> p_content then
      raise exception 'same number, other content: % %', p_session, p_seq;
    end if;
    return answered.units;
  end if;

  if p_kind = 'CREATE' then
    insert into charging_session (tenant_id, id, account_id, charging_id, state, last_seq,
      last_request_at, expires_at, opened_at)
    values (p_tenant, p_session, p_account, p_session::text, 'OPEN', p_seq,
      p_now, p_now + interval '1 hour', p_now);
    update charging_account set open_sessions = open_sessions + 1
    where tenant_id = p_tenant and id = p_account;
  else
    for part in
      select r.id, r.bucket_id, r.units::bigint as units
      from reservation r
      join bucket b on b.tenant_id = r.tenant_id and b.id = r.bucket_id
      where r.tenant_id = p_tenant and r.session_id = p_session and r.state = 'ACTIVE'
      order by b.priority
    loop
      units_now := least(open_units, part.units);
      open_units := open_units - units_now;
      update bucket set used = used + units_now, reserved = reserved - part.units
      where tenant_id = p_tenant and id = part.bucket_id;
      update reservation set state = case when units_now > 0 then 'SETTLED' else 'RELEASED' end
      where tenant_id = p_tenant and id = part.id;
      insert into balance_entry (tenant_id, bucket_id, kind, d_used, d_reserved, ref_type, ref_id)
      values (p_tenant, part.bucket_id, 'SETTLE', units_now, -part.units, 'OPERATION',
        p_session || ':' || p_seq);
    end loop;
    if open_units > 0 then
      raise exception 'used more than granted: % %', p_session, p_seq;
    end if;
    if p_used > 0 then
      insert into charge (tenant_id, id, source, source_ref, account_id, rating_group, event_start,
        event_end, units, currency)
      values (p_tenant, p_charge, 'SESSION', p_session || ':10:' || p_seq, p_account, 10, p_now,
        p_now, p_used, 'EUR');
      insert into outbox_event (tenant_id, type, partition, payload)
      values (p_tenant, 'charge.recorded', p_partition, jsonb_build_object('charge', p_charge::text));
    end if;
    update charging_session
    set last_seq = p_seq, last_request_at = p_now, expires_at = p_now + interval '1 hour',
      state = case when p_kind = 'RELEASE' then 'RELEASED' else 'OPEN' end,
      closed_at = case when p_kind = 'RELEASE' then p_now end
    where tenant_id = p_tenant and id = p_session;
    if p_kind = 'RELEASE' then
      update charging_account set open_sessions = open_sessions - 1
      where tenant_id = p_tenant and id = p_account;
    end if;
  end if;

  if missing > 0 then
    for part in
      select id, (granted - used - reserved)::bigint as units
      from bucket
      where tenant_id = p_tenant and account_id = p_account and valid_to > p_now
        and valid_from <= p_now and 10 = any(rating_groups)
      order by priority, valid_to
    loop
      units_now := least(missing, part.units);
      continue when units_now <= 0;
      missing := missing - units_now;
      granted_units := granted_units + units_now;
      update bucket set reserved = reserved + units_now
      where tenant_id = p_tenant and id = part.id;
      insert into reservation (tenant_id, session_id, rating_group, bucket_id, units, state)
      values (p_tenant, p_session, 10, part.id, units_now, 'ACTIVE');
      insert into balance_entry (tenant_id, bucket_id, kind, d_used, d_reserved, ref_type, ref_id)
      values (p_tenant, part.id, 'RESERVE', 0, units_now, 'OPERATION', p_session || ':' || p_seq);
    end loop;
  end if;

  insert into charging_operation (tenant_id, session_id, seq, kind, content_hash, status, body)
  values (p_tenant, p_session, p_seq, p_kind, p_content, 200,
    jsonb_build_object('granted', granted_units));
  return granted_units;
end
$$
