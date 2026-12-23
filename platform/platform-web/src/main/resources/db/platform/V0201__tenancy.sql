create table tenant (
  id uuid primary key,
  slug varchar(40) not null unique check (slug ~ '^[a-z][a-z0-9-]*$'),
  name varchar(120) not null,
  currency char(3) not null check (currency ~ '^[A-Z]{3}$'),
  zone varchar(64) not null,
  status varchar(10) not null default 'ACTIVE' check (status in ('ACTIVE', 'CLOSED'))
);

do $$
begin
  execute format('grant select on tenant to %I', current_database() || '_app');
end
$$;

create function enable_tenant_rls(protected regclass) returns void
language plpgsql as $$
begin
  execute format('alter table %s enable row level security', protected);
  execute format('alter table %s force row level security', protected);
  execute format(
    'create policy tenant_rows on %s
       using (tenant_id = nullif(current_setting(''app.tenant_id'', true), '''')::uuid)
       with check (tenant_id = nullif(current_setting(''app.tenant_id'', true), '''')::uuid)',
    protected);
end
$$;
