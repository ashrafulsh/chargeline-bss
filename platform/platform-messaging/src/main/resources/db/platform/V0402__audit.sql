create table audit_chain (
  tenant_id uuid primary key,
  last_seq bigint not null,
  last_hash bytea not null
);

create table audit_entry (
  tenant_id uuid not null,
  seq bigint not null,
  id uuid not null,
  actor_id varchar(80) not null,
  actor_kind varchar(7) not null check (actor_kind in ('USER', 'SERVICE', 'NETWORK')),
  role varchar(40),
  action varchar(80) not null,
  subject_type varchar(40) not null,
  subject_id varchar(200) not null,
  reason varchar(500),
  source_ip inet,
  trace_id char(32),
  before jsonb,
  after jsonb,
  at timestamptz not null,
  prev_hash bytea not null,
  hash bytea not null,
  primary key (tenant_id, seq)
);

select enable_tenant_rls('audit_chain');
select enable_tenant_rls('audit_entry');

do $$
begin
  execute format('grant select, insert, update on audit_chain to %I', current_database() || '_app');
  execute format('grant select, insert on audit_entry to %I', current_database() || '_app');
end
$$;
