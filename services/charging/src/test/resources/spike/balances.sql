create schema spike;
set search_path = spike;

create table charging_account (
  tenant_id uuid not null,
  id uuid not null,
  kind varchar(10) not null,
  currency char(3) not null,
  cycle_day int not null,
  credit_limit numeric(19,6) not null default 0,
  status varchar(12) not null,
  open_sessions int not null default 0,
  primary key (tenant_id, id)
);

create table bucket (
  tenant_id uuid not null,
  id uuid not null,
  account_id uuid not null,
  role varchar(8) not null default 'FUNDING' check (role in ('FUNDING', 'LIMIT')),
  unit varchar(10) not null default 'BYTE',
  rating_groups int[] not null default '{10}',
  granted numeric(24,6) not null,
  used numeric(24,6) not null default 0,
  reserved numeric(24,6) not null default 0,
  priority int not null,
  valid_from timestamptz not null,
  valid_to timestamptz not null,
  primary key (tenant_id, id),
  foreign key (tenant_id, account_id) references charging_account (tenant_id, id),
  constraint bucket_not_overspent check (role = 'LIMIT' or granted - used - reserved >= 0),
  constraint bucket_not_negative check (used >= 0 and reserved >= 0)
) with (fillfactor = 80);
create index bucket_of_account on bucket (tenant_id, account_id, valid_to);

create table balance_entry (
  id bigint generated always as identity primary key,
  tenant_id uuid not null,
  bucket_id uuid not null,
  kind varchar(20) not null,
  d_granted numeric(24,6) not null default 0,
  d_used numeric(24,6) not null default 0,
  d_reserved numeric(24,6) not null default 0,
  ref_type varchar(20) not null,
  ref_id varchar(120) not null,
  txid xid8 not null default pg_current_xact_id(),
  at timestamptz not null default now(),
  unique (tenant_id, bucket_id, kind, ref_type, ref_id)
);
create index balance_entry_txid on balance_entry (tenant_id, txid);

create table charge (
  tenant_id uuid not null,
  id uuid not null,
  source varchar(10) not null,
  source_ref varchar(120) not null,
  rating_version int not null default 1,
  account_id uuid not null,
  rating_group int,
  event_start timestamptz not null,
  event_end timestamptz not null,
  units numeric(24,6) not null,
  net numeric(19,6) not null default 0,
  currency char(3) not null,
  explanation jsonb not null default '{}',
  txid xid8 not null default pg_current_xact_id(),
  primary key (tenant_id, id, event_end),
  unique (tenant_id, source, source_ref, rating_version, event_end)
) partition by range (event_end);

do $$
declare
  first_day date := date_trunc('month', now() at time zone 'UTC')::date;
begin
  for month in -1..1 loop
    execute format(
      'create table charge_%s partition of charge for values from (%L) to (%L)',
      month + 1,
      (first_day + make_interval(months => month))::timestamp at time zone 'UTC',
      (first_day + make_interval(months => month + 1))::timestamp at time zone 'UTC');
  end loop;
end
$$;

create table charging_session (
  tenant_id uuid not null,
  id uuid not null,
  account_id uuid not null,
  charging_id varchar(40) not null,
  state varchar(10) not null,
  last_seq bigint not null,
  last_request_at timestamptz not null,
  expires_at timestamptz not null,
  opened_at timestamptz not null,
  closed_at timestamptz,
  primary key (tenant_id, id)
);
create index charging_session_expiry on charging_session (expires_at) where state = 'OPEN';

create table reservation (
  tenant_id uuid not null,
  id bigint generated always as identity primary key,
  session_id uuid not null,
  rating_group int not null,
  bucket_id uuid not null,
  units numeric(24,6) not null,
  state varchar(10) not null check (state in ('ACTIVE', 'SETTLED', 'RELEASED'))
);
create index reservation_active on reservation (tenant_id, bucket_id) where state = 'ACTIVE';
create index reservation_of_session on reservation (tenant_id, session_id) where state = 'ACTIVE';

create table charging_operation (
  tenant_id uuid not null,
  session_id uuid not null,
  seq bigint not null,
  kind varchar(10) not null,
  content_hash bytea not null,
  status int not null,
  body jsonb not null,
  at timestamptz not null default now(),
  primary key (tenant_id, session_id, seq, kind)
);

create table outbox_event (
  id bigint generated always as identity primary key,
  tenant_id uuid not null,
  type varchar(40) not null,
  partition int not null,
  payload jsonb not null,
  held boolean not null default false,
  txid xid8 not null default pg_current_xact_id(),
  created_at timestamptz not null default clock_timestamp(),
  published_at timestamptz
);
create index outbox_event_waiting on outbox_event (id) where published_at is null;
create index outbox_event_waiting_txid on outbox_event (txid) where published_at is null and not held;

do $$
declare
  name text;
begin
  foreach name in array array[
    'charging_account', 'bucket', 'balance_entry', 'charge', 'charging_session', 'reservation',
    'charging_operation'
  ] loop
    execute format('alter table %I enable row level security', name);
    execute format('alter table %I force row level security', name);
    execute format(
      'create policy tenant on %I using (tenant_id = nullif(current_setting(''app.tenant_id'', true), '''')::uuid)',
      name);
  end loop;
end
$$;
