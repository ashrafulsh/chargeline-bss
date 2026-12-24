create table probe (
  tenant_id uuid not null,
  id uuid not null,
  label varchar(80) not null,
  primary key (tenant_id, id)
);

select enable_tenant_rls('probe');

grant select, insert, update, delete on probe to commerce_app;

create table rules (
  tenant_id uuid not null,
  id uuid not null,
  label varchar(80) not null,
  version bigint not null default 0,
  primary key (tenant_id, id)
);

select enable_tenant_rls('rules');

grant select, insert, update, delete on rules to commerce_app;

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

select enable_tenant_rls('tenant_key');

grant select, insert on tenant_key to commerce_app;
