create or replace function ensure_month_partitions(target regclass, from_month date, to_month date) returns void
language plpgsql security definer set search_path = public, pg_temp as $$
declare
  key_column name;
  rest regclass;
  month_start timestamptz;
  month_end timestamptz;
  part name;
  has_tenants boolean := exists (
    select from pg_attribute
     where attrelid = target and attname = 'tenant_id' and not attisdropped);
begin
  select a.attname into key_column
    from pg_partitioned_table p
    join pg_class c on c.oid = p.partrelid and c.relowner = current_user::regrole
    join pg_attribute a on a.attrelid = p.partrelid and a.attnum = p.partattrs[0]
   where p.partrelid = target and p.partstrat = 'r' and p.partnatts = 1;
  if key_column is null or to_month > from_month + 1200 then
    raise exception '% has no months, or too many are asked for', target;
  end if;
  perform pg_advisory_xact_lock(hashtext('month-partitions'), target::oid::int);
  select nullif(partdefid, 0) into rest from pg_partitioned_table where partrelid = target;
  if rest is null then
    part := (select relname from pg_class where oid = target) || '_rest';
    execute format('create table %I partition of %s default', part, target);
    rest := part::text::regclass;
    if has_tenants then
      perform plan_alike_for_every_tenant(rest);
    end if;
  end if;
  for month_start in
    select month at time zone 'UTC'
      from generate_series(date_trunc('month', from_month::timestamp), to_month, interval '1 month') as month
  loop
    month_end := (month_start at time zone 'UTC' + interval '1 month') at time zone 'UTC';
    part := (select relname from pg_class where oid = target) || to_char(month_start at time zone 'UTC', '"_"YYYY"_"MM');
    continue when to_regclass(format('%I', part)) is not null;
    execute format('lock table %s in access exclusive mode', rest);
    execute format('create table %I (like %s including defaults including constraints)', part, target);
    if has_tenants then
      perform plan_alike_for_every_tenant(format('%I', part)::regclass);
    end if;
    execute format(
      'with moved as (delete from %s where %I >= $1 and %I < $2 returning *) insert into %I select * from moved',
      rest, key_column, key_column, part)
      using month_start, month_end;
    execute format('alter table %s attach partition %I for values from (%L) to (%L)', target, part, month_start, month_end);
  end loop;
end
$$;
