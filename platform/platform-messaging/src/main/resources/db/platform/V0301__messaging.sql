create table outbox_event (
  id bigint generated always as identity primary key,
  event_id uuid not null unique,
  tenant_id uuid not null,
  destination varchar(6) not null check (destination in ('kafka', 'rabbit')),
  target varchar(80) not null,
  event_key varchar(80) not null,
  partition_no int,
  type varchar(80) not null,
  schema_version int not null,
  payload jsonb not null,
  headers jsonb not null default '{}',
  txid xid8 not null default pg_current_xact_id(),
  held boolean not null default false,
  created_at timestamptz not null,
  published_at timestamptz,
  attempts int not null default 0
);

create index outbox_waiting on outbox_event (destination, id) where published_at is null;

create table inbox_message (
  consumer varchar(60) not null,
  message_id uuid not null,
  received_at timestamptz not null,
  primary key (consumer, message_id)
);

do $$
begin
  execute format('grant select, insert, update, delete on outbox_event to %I', current_database() || '_app');
  execute format('grant select, insert, delete on inbox_message to %I', current_database() || '_app');
end
$$;
