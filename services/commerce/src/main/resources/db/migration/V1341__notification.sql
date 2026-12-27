create table notification_template (
  id uuid not null,
  tenant_id uuid not null,
  version int not null check (version > 0),
  type varchar(40) not null,
  channel varchar(10) not null check (channel in ('EMAIL', 'SMS')),
  language varchar(2) not null default 'en' check (language ~ '^[a-z]{2}$'),
  subject varchar(150),
  body varchar(10000) not null,
  urgent boolean not null default false,
  no_daily_limit boolean not null default false,
  state varchar(10) not null default 'ACTIVE' check (state in ('ACTIVE', 'OLD')),
  created_at timestamptz not null,
  primary key (tenant_id, id, version),
  unique (tenant_id, type, channel, language, version),
  check ((channel = 'EMAIL') = (subject is not null))
);

create unique index notification_template_one_active
  on notification_template (tenant_id, type, channel, language) where state = 'ACTIVE';

create table notification (
  id uuid primary key,
  tenant_id uuid not null,
  account_id uuid not null,
  customer_id uuid not null,
  type varchar(40) not null,
  channel varchar(10) not null check (channel in ('EMAIL', 'SMS')),
  dedupe_key varchar(100) not null,
  template_id uuid not null,
  template_version int not null,
  params jsonb not null,
  body_preview varchar(80),
  state varchar(10) not null check (state in ('PLANNED', 'QUEUED', 'SENT', 'FAILED', 'SUPPRESSED')),
  reason varchar(30),
  attempts int not null default 0 check (attempts >= 0),
  local_day date not null,
  counts boolean not null,
  created_at timestamptz not null,
  due_at timestamptz not null,
  send_after timestamptz not null,
  sent_at timestamptz,
  provider_ref varchar(100),
  unique (tenant_id, dedupe_key),
  foreign key (tenant_id, account_id) references billing_account (tenant_id, id),
  foreign key (tenant_id, customer_id) references customer (tenant_id, id),
  foreign key (tenant_id, template_id, template_version)
    references notification_template (tenant_id, id, version),
  check ((state = 'SENT') = (sent_at is not null)),
  check ((state in ('FAILED', 'SUPPRESSED')) <= (reason is not null))
);

create index notification_of_account on notification (tenant_id, account_id, id desc);
create index notification_of_day on notification (tenant_id, account_id, local_day) where counts;
create index notification_waiting on notification (tenant_id, send_after)
  where state in ('PLANNED', 'QUEUED');

select enable_tenant_rls('notification_template');
select enable_tenant_rls('notification');

grant select, insert, update on notification_template to commerce_app;
grant select, insert, update on notification to commerce_app;
