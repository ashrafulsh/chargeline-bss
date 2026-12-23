create table audit_archive (
  tenant_id uuid not null,
  service varchar(20) not null,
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
  primary key (tenant_id, id, at)
) partition by range (at);

create index audit_archive_newest on audit_archive (tenant_id, at desc, id desc);
create index audit_archive_subject on audit_archive (tenant_id, subject_id, subject_type, at desc, id desc);
create index audit_archive_actor on audit_archive (tenant_id, actor_id, at desc, id desc);
create index audit_archive_action on audit_archive (tenant_id, action, at desc, id desc);
create index audit_archive_chain_order on audit_archive (tenant_id, service, seq, id);

select ensure_month_partitions('audit_archive', (now() - interval '4 months')::date, (now() + interval '3 months')::date);

create table audit_archive_chain (
  tenant_id uuid not null,
  service varchar(20) not null,
  last_seq bigint not null,
  last_hash bytea not null,
  primary key (tenant_id, service)
);

create table audit_finding (
  tenant_id uuid not null,
  service varchar(20) not null,
  seq bigint not null,
  fault varchar(8) not null check (fault in ('GAP', 'CHANGED', 'REPEATED')),
  found_at timestamptz not null default now(),
  primary key (tenant_id, service, seq, fault)
);

create table audit_verification (
  tenant_id uuid not null,
  id uuid not null,
  asked_at timestamptz not null,
  finished_at timestamptz,
  chains jsonb,
  primary key (tenant_id, id)
);

select enable_tenant_rls('audit_archive');
select enable_tenant_rls('audit_archive_chain');
select enable_tenant_rls('audit_finding');
select enable_tenant_rls('audit_verification');

grant select, insert on audit_archive, audit_finding to insight_app;
grant select, insert, update on audit_archive_chain, audit_verification to insight_app;
