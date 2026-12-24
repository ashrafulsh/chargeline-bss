create table tenant_key (
  id uuid primary key,
  tenant_id uuid not null,
  purpose varchar(10) not null check (purpose in ('DATA', 'SEARCH')),
  key_version int not null check (key_version > 0),
  wrapped_key bytea not null,
  state varchar(10) not null default 'ACTIVE' check (state in ('ACTIVE', 'OLD')),
  created_at timestamptz not null default now(),
  unique (tenant_id, purpose, key_version)
);

create unique index tenant_key_one_active
  on tenant_key (tenant_id, purpose) where state = 'ACTIVE';

create table customer (
  id uuid primary key,
  tenant_id uuid not null,
  row_version bigint not null default 1,
  kind varchar(12) not null check (kind in ('INDIVIDUAL', 'ORGANISATION')),
  display_name varchar(120) not null,
  name_key text collate "C" not null generated always as (lower(display_name)) stored,
  parent_id uuid,
  segment varchar(10) not null check (segment in ('CONSUMER', 'BUSINESS')),
  state varchar(10) not null default 'ACTIVE' check (state in ('ACTIVE', 'CLOSED')),
  birth_date_enc bytea,
  document_enc bytea,
  document_token bytea,
  login_subject varchar(64) unique,
  created_at timestamptz not null default now(),
  closed_at timestamptz,
  erased_at timestamptz,
  unique (tenant_id, id),
  foreign key (tenant_id, parent_id) references customer (tenant_id, id),
  check (parent_id is null or (kind = 'ORGANISATION' and parent_id <> id)),
  check ((state = 'CLOSED') = (closed_at is not null)),
  check ((document_enc is null) = (document_token is null)),
  check (erased_at is null
    or (state = 'CLOSED' and birth_date_enc is null and document_enc is null and login_subject is null))
);

create index customer_by_name on customer (tenant_id, name_key, id);
create index customer_by_kind on customer (tenant_id, kind, name_key, id);
create index customer_children on customer (tenant_id, parent_id) where parent_id is not null;
create index customer_by_document
  on customer (tenant_id, document_token) where document_token is not null;

create table contact_point (
  id uuid primary key,
  tenant_id uuid not null,
  customer_id uuid not null,
  kind varchar(10) not null check (kind in ('EMAIL', 'PHONE', 'ADDRESS')),
  value_enc bytea,
  token bytea,
  is_primary boolean not null,
  verified_at timestamptz,
  created_at timestamptz not null default now(),
  unique (tenant_id, id),
  foreign key (tenant_id, customer_id) references customer (tenant_id, id),
  check ((token is not null) = (value_enc is not null and kind <> 'ADDRESS'))
);

create index contact_point_of_customer on contact_point (tenant_id, customer_id);
create index contact_point_by_token on contact_point (tenant_id, token) where token is not null;
create unique index contact_point_one_primary
  on contact_point (tenant_id, customer_id, kind) where is_primary;

create table account_series (
  tenant_id uuid not null,
  prefix varchar(8) not null,
  next_no bigint not null check (next_no > 0),
  primary key (tenant_id, prefix)
);

create table billing_account (
  id uuid primary key,
  tenant_id uuid not null,
  row_version bigint not null default 1,
  customer_id uuid not null,
  number varchar(20) collate "C" not null,
  kind varchar(10) not null check (kind in ('POSTPAID', 'PREPAID')),
  currency char(3) not null,
  zone varchar(64) not null,
  cycle_day smallint not null check (cycle_day between 1 and 31),
  next_cycle_day smallint check (next_cycle_day between 1 and 31),
  next_cycle_from date,
  payment_terms_days smallint not null check (payment_terms_days between 0 and 60),
  credit_limit numeric(19, 6),
  segment varchar(10) not null check (segment in ('CONSUMER', 'BUSINESS')),
  risk varchar(10) not null check (risk in ('LOW', 'MEDIUM', 'HIGH')),
  state varchar(15) not null default 'OPEN' check (state in ('OPEN', 'FINAL_BILLING', 'CLOSED')),
  opened_at timestamptz not null,
  closed_at timestamptz,
  unique (tenant_id, id),
  unique (tenant_id, number),
  foreign key (tenant_id, customer_id) references customer (tenant_id, id),
  check ((next_cycle_day is null) = (next_cycle_from is null)),
  check ((kind = 'POSTPAID') = (credit_limit is not null)),
  check (credit_limit is null or credit_limit >= 0),
  check ((state = 'CLOSED') = (closed_at is not null))
);

create index billing_account_of_customer on billing_account (tenant_id, customer_id);

create index audit_entry_reveals
  on audit_entry (tenant_id, actor_id, at) where action = 'customer.reveal';

select enable_tenant_rls('tenant_key');
select enable_tenant_rls('customer');
select enable_tenant_rls('contact_point');
select enable_tenant_rls('account_series');
select enable_tenant_rls('billing_account');

grant select, insert on tenant_key to commerce_app;
grant select, insert, update on customer to commerce_app;
grant select, insert, update, delete on contact_point to commerce_app;
grant select, insert, update on account_series to commerce_app;
grant select, insert, update on billing_account to commerce_app;
