create table probe_effect (
  tenant_id uuid not null,
  id bigint generated always as identity,
  consumer varchar(60) not null,
  message_id uuid not null,
  event_key varchar(80) not null,
  number int not null,
  primary key (tenant_id, id)
);

create table probe_view (
  tenant_id uuid not null,
  event_key varchar(80) not null,
  version int not null,
  primary key (tenant_id, event_key)
);

select enable_tenant_rls('probe_effect');
select enable_tenant_rls('probe_view');

grant select, insert on probe_effect to commerce_app;
grant select, insert, update on probe_view to commerce_app;

create table probe_month (
  tenant_id uuid not null,
  id uuid not null,
  happened_at timestamptz not null,
  note text not null default 'nothing',
  primary key (tenant_id, id, happened_at)
) partition by range (happened_at);

select enable_tenant_rls('probe_month');

grant select, insert on probe_month to commerce_app;
