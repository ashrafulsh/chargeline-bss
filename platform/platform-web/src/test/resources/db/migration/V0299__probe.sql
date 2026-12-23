create table probe (
  tenant_id uuid not null,
  id uuid not null,
  label varchar(80) not null,
  primary key (tenant_id, id)
);

select enable_tenant_rls('probe');

grant select, insert, update, delete on probe to commerce_app;
