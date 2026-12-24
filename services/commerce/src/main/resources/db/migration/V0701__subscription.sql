create extension if not exists btree_gist;

create table msisdn (
  id uuid primary key,
  tenant_id uuid not null,
  number varchar(16) collate "C" not null check (number ~ '^\+[1-9][0-9]{6,14}$'),
  reversed text collate "C" not null generated always as (reverse(number)) stored,
  state varchar(10) not null default 'AVAILABLE'
    check (state in ('AVAILABLE', 'RESERVED', 'ASSIGNED', 'QUARANTINE', 'RETIRED')),
  reserved_until timestamptz,
  reserved_by varchar(80),
  quarantine_until timestamptz,
  created_at timestamptz not null default now(),
  unique (tenant_id, id),
  unique (tenant_id, number),
  check ((state = 'RESERVED') = (reserved_until is not null)),
  check ((reserved_until is null) = (reserved_by is null)),
  check ((state = 'QUARANTINE') = (quarantine_until is not null))
);

create index msisdn_by_state on msisdn (tenant_id, state, number);
create index msisdn_by_ending on msisdn (tenant_id, reversed);
create index msisdn_reserved on msisdn (tenant_id, reserved_until) where state = 'RESERVED';
create index msisdn_in_quarantine
  on msisdn (tenant_id, quarantine_until) where state = 'QUARANTINE';

create table sim_card (
  id uuid primary key,
  tenant_id uuid not null,
  iccid varchar(20) collate "C" not null check (iccid ~ '^[0-9]{18,20}$'),
  supi varchar(20) collate "C" not null check (supi ~ '^imsi-[0-9]{15}$'),
  reversed text collate "C" not null generated always as (reverse(iccid)) stored,
  state varchar(10) not null default 'AVAILABLE'
    check (state in ('AVAILABLE', 'RESERVED', 'ASSIGNED', 'RETIRED')),
  created_at timestamptz not null default now(),
  unique (tenant_id, id),
  unique (tenant_id, iccid),
  unique (tenant_id, supi)
);

create index sim_card_by_state on sim_card (tenant_id, state, iccid);
create index sim_card_by_ending on sim_card (tenant_id, reversed);

create table subscription (
  id uuid primary key,
  tenant_id uuid not null,
  row_version bigint not null,
  billing_account_id uuid not null,
  customer_id uuid not null,
  state varchar(17) not null check (state in ('CREATED', 'PENDING_ACTIVE', 'ACTIVE', 'SUSPENDED',
    'PENDING_TERMINATE', 'TERMINATED', 'CANCELLED')),
  suspension_reasons text[] not null default '{}'
    check (suspension_reasons <@ array['CUSTOMER', 'DUNNING', 'FRAUD']),
  restriction varchar(15) not null default 'NONE' check (restriction in ('NONE', 'OUTGOING_BARRED')),
  msisdn_id uuid,
  sim_card_id uuid,
  access_ref varchar(40) collate "C",
  created_at timestamptz not null,
  activated_at timestamptz,
  terminate_at timestamptz,
  terminated_at timestamptz,
  unique (tenant_id, id),
  foreign key (tenant_id, billing_account_id) references billing_account (tenant_id, id),
  foreign key (tenant_id, customer_id) references customer (tenant_id, id),
  foreign key (tenant_id, msisdn_id) references msisdn (tenant_id, id),
  foreign key (tenant_id, sim_card_id) references sim_card (tenant_id, id),
  check ((msisdn_id is null) = (sim_card_id is null)),
  check ((msisdn_id is null) <> (access_ref is null)),
  check (state <> 'ACTIVE' or cardinality(suspension_reasons) = 0),
  check (state <> 'SUSPENDED' or cardinality(suspension_reasons) > 0),
  check (state <> 'PENDING_TERMINATE' or terminate_at is not null),
  check ((state = 'TERMINATED') = (terminated_at is not null))
);

create unique index subscription_one_number on subscription (tenant_id, msisdn_id)
  where state not in ('TERMINATED', 'CANCELLED');
create unique index subscription_one_sim on subscription (tenant_id, sim_card_id)
  where state not in ('TERMINATED', 'CANCELLED');
create unique index subscription_one_access on subscription (tenant_id, access_ref)
  where state not in ('TERMINATED', 'CANCELLED');
create index subscription_of_account on subscription (tenant_id, billing_account_id, id);
create index subscription_due
  on subscription (tenant_id, terminate_at) where state = 'PENDING_TERMINATE';
create index subscription_export on subscription (tenant_id, id) where activated_at is not null;

create table subscription_item (
  id uuid primary key,
  tenant_id uuid not null,
  subscription_id uuid not null,
  offering_version_id uuid not null,
  role varchar(5) not null check (role in ('MAIN', 'ADDON')),
  from_at timestamptz not null,
  to_at timestamptz,
  foreign key (tenant_id, subscription_id) references subscription (tenant_id, id),
  foreign key (tenant_id, offering_version_id) references offering_version (tenant_id, id),
  check (to_at > from_at),
  constraint subscription_item_one_main
    exclude using gist (subscription_id with =, tstzrange(from_at, to_at) with &&)
    where (role = 'MAIN') deferrable initially deferred
);

create index subscription_item_of_line on subscription_item (tenant_id, subscription_id, from_at);
create index subscription_item_by_offer
  on subscription_item (tenant_id, offering_version_id, to_at);

create table subscription_status_history (
  tenant_id uuid not null,
  subscription_id uuid not null,
  version bigint not null,
  from_state varchar(17),
  to_state varchar(17) not null,
  action varchar(15) not null,
  reason varchar(10),
  actor varchar(80),
  at timestamptz not null,
  primary key (tenant_id, subscription_id, version),
  foreign key (tenant_id, subscription_id) references subscription (tenant_id, id)
);

select enable_tenant_rls('msisdn');
select enable_tenant_rls('sim_card');
select enable_tenant_rls('subscription');
select enable_tenant_rls('subscription_item');
select enable_tenant_rls('subscription_status_history');

grant select, insert, update on msisdn to commerce_app;
grant select, insert, update on sim_card to commerce_app;
grant select, insert, update on subscription to commerce_app;
grant select, insert, update, delete on subscription_item to commerce_app;
grant select, insert on subscription_status_history to commerce_app;
