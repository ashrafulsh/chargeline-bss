create table idempotency_record (
  tenant_id uuid not null,
  principal varchar(80) not null,
  key varchar(64) not null,
  request_hash bytea not null,
  status int not null,
  headers text not null,
  body text not null,
  expires_at timestamptz not null,
  primary key (tenant_id, principal, key)
);

create index idempotency_expired on idempotency_record (tenant_id, expires_at);

select enable_tenant_rls('idempotency_record');

do $$
begin
  execute format('grant select, insert, update, delete on idempotency_record to %I', current_database() || '_app');
end
$$;
