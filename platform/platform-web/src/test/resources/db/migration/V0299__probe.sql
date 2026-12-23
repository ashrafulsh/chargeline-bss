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
