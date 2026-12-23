create schema spike;
set search_path = spike;

create table bill_run_account (
  tenant_id uuid not null,
  run_id uuid not null,
  account_id uuid not null,
  part int not null,
  primary key (tenant_id, run_id, account_id)
);

create table bill_run_result (
  id bigint generated always as identity primary key,
  tenant_id uuid not null,
  run_id uuid not null,
  account_id uuid not null,
  part int not null,
  worker varchar(80) not null,
  at timestamptz not null default clock_timestamp()
);

do $$
declare
  name text;
begin
  foreach name in array array['bill_run_account', 'bill_run_result'] loop
    execute format('alter table %I enable row level security', name);
    execute format('alter table %I force row level security', name);
    execute format(
      'create policy tenant on %I using (tenant_id = nullif(current_setting(''app.tenant_id'', true), '''')::uuid)',
      name);
  end loop;
end
$$;
