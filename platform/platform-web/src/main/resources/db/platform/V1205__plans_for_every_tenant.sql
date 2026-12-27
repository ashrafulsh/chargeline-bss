create function plan_alike_for_every_tenant(target regclass) returns void
language plpgsql set search_path = public, pg_temp as $$
declare
  part record;
begin
  for part in
    select c.oid::regclass as name, n.nspname::text as schema, c.relname::text as relation
      from pg_class c
      join pg_namespace n on n.oid = c.relnamespace
     where c.oid = target
        or c.oid in (select relid from pg_partition_tree(target))
  loop
    execute format('alter table %s alter column tenant_id set statistics 0', part.name);
    perform pg_clear_attribute_stats(part.schema, part.relation, 'tenant_id', false);
    perform pg_clear_attribute_stats(part.schema, part.relation, 'tenant_id', true);
  end loop;
end
$$;

revoke execute on function plan_alike_for_every_tenant(regclass) from public;

create or replace function enable_tenant_rls(protected regclass) returns void
language plpgsql as $$
begin
  execute format('alter table %s enable row level security', protected);
  execute format('alter table %s force row level security', protected);
  execute format(
    'create policy tenant_rows on %s
       using (tenant_id = nullif(current_setting(''app.tenant_id'', true), '''')::uuid)
       with check (tenant_id = nullif(current_setting(''app.tenant_id'', true), '''')::uuid)',
    protected);
  perform plan_alike_for_every_tenant(protected);
end
$$;

select plan_alike_for_every_tenant(polrelid) from pg_policy where polname = 'tenant_rows';
