create or replace function plan_alike_for_every_tenant(target regclass) returns void
language plpgsql set search_path = public, pg_temp as $$
declare
  part record;
begin
  for part in
    select c.oid::regclass as name, n.nspname::text as schema, c.relname::text as relation,
           c.relkind = 'p' as is_parent
      from pg_class c
      join pg_namespace n on n.oid = c.relnamespace
     where c.oid = target
        or c.oid in (select relid from pg_partition_tree(target))
  loop
    execute format('alter table %s alter column tenant_id set statistics 0', part.name);
    perform pg_clear_attribute_stats(part.schema, part.relation, 'tenant_id', false);
    perform pg_clear_attribute_stats(part.schema, part.relation, 'tenant_id', true);
    perform pg_restore_attribute_stats(
      'schemaname', part.schema,
      'relname', part.relation,
      'attname', 'tenant_id',
      'inherited', part.is_parent,
      'null_frac', 0::real,
      'avg_width', 16,
      'n_distinct', 1::real);
  end loop;
end
$$;

select plan_alike_for_every_tenant(polrelid) from pg_policy where polname = 'tenant_rows';
