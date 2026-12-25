create table nf_registration (
  client_id varchar(60) primary key,
  tenant_id uuid not null,
  nf_name varchar(80) not null,
  node_functionality varchar(40) not null,
  cert_subject varchar(200) not null,
  notify_prefix varchar(200) not null,
  files_too boolean not null default true,
  redirect_to varchar(200),
  state varchar(7) not null default 'ACTIVE' check (state in ('ACTIVE', 'BLOCKED')),
  created_at timestamptz not null default now()
);

create function network_client(asked varchar) returns setof nf_registration
language sql stable security definer set search_path = public, pg_temp as $$
  select n.*
    from nf_registration n
    join tenant t on t.id = n.tenant_id and t.status = 'ACTIVE'
   where n.client_id = asked and n.state = 'ACTIVE'
$$;

revoke all on nf_registration from public;
revoke all on function network_client(varchar) from public;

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

create table charging_session (
  id uuid not null,
  tenant_id uuid not null,
  account_id uuid not null,
  subscription_id uuid not null,
  client_id varchar(60) not null,
  charging_id varchar(60),
  initial_key bytea,
  state varchar(8) not null check (state in ('OPEN', 'RELEASED', 'EXPIRED', 'ABORTED')),
  last_seq bigint not null check (last_seq >= 0),
  notify_uri varchar(300),
  anomalies text[] not null default '{}',
  known_since timestamptz,
  opened_at timestamptz not null,
  last_request_at timestamptz not null,
  expires_at timestamptz not null,
  closed_at timestamptz,
  primary key (tenant_id, id),
  foreign key (tenant_id, account_id) references charging_account (tenant_id, id),
  foreign key (tenant_id, subscription_id) references charged_subscription (tenant_id, id),
  check ((state = 'OPEN') = (closed_at is null))
) with (fillfactor = 80);

create index charging_session_initial on charging_session (tenant_id, initial_key, opened_at desc);
create index charging_session_expiry on charging_session (tenant_id, expires_at) where state = 'OPEN';
create index charging_session_of_account on charging_session (tenant_id, account_id, opened_at desc, id);

create table reservation (
  id uuid not null,
  tenant_id uuid not null,
  session_id uuid not null,
  rating_group int not null,
  bucket_id uuid not null,
  units numeric(24, 6) not null default 0 check (units >= 0),
  money numeric(24, 6) not null default 0 check (money >= 0),
  price_ref uuid,
  state varchar(8) not null default 'ACTIVE' check (state in ('ACTIVE', 'SETTLED', 'RELEASED')),
  created_at timestamptz not null default now(),
  primary key (tenant_id, id),
  foreign key (tenant_id, session_id) references charging_session (tenant_id, id),
  foreign key (tenant_id, bucket_id) references bucket (tenant_id, id),
  check ((units = 0) <> (money = 0))
) with (fillfactor = 80);

create index reservation_active_of_bucket on reservation (tenant_id, bucket_id) where state = 'ACTIVE';
create index reservation_active_of_session on reservation (tenant_id, session_id) where state = 'ACTIVE';

create table charging_operation (
  session_id uuid not null,
  tenant_id uuid not null,
  seq bigint not null,
  kind varchar(7) not null check (kind in ('CREATE', 'UPDATE', 'RELEASE', 'EVENT')),
  content_hash bytea not null,
  status int not null,
  body jsonb,
  at timestamptz not null default now(),
  primary key (tenant_id, session_id, seq, kind)
);

create table usage_container (
  session_id uuid not null,
  tenant_id uuid not null,
  rating_group int not null,
  local_seq bigint not null,
  primary key (tenant_id, session_id, rating_group, local_seq)
);

create table usage_match (
  id uuid not null,
  tenant_id uuid not null,
  kind varchar(7) not null check (kind in ('SESSION', 'EVENT')),
  subscription_id uuid not null,
  charging_id varchar(60),
  rating_group int not null,
  live_session_id uuid,
  opened_at timestamptz,
  files_expected boolean not null,
  time_known boolean not null default true,
  from_at timestamptz not null,
  to_at timestamptz not null,
  ended_at timestamptz,
  final_record boolean not null default false,
  online_units bigint not null default 0 check (online_units >= 0),
  record_units bigint not null default 0 check (record_units >= 0),
  booked_units bigint not null default 0,
  rating_version int not null default 1,
  primary key (tenant_id, id),
  foreign key (tenant_id, subscription_id) references charged_subscription (tenant_id, id),
  constraint usage_match_booked check (booked_units = greatest(online_units, record_units)),
  check (from_at <= to_at),
  check (charging_id is not null or not files_expected or kind = 'EVENT')
) with (fillfactor = 80);

create unique index usage_match_live on usage_match (tenant_id, live_session_id, rating_group)
  where live_session_id is not null and kind = 'SESSION';
create index usage_match_by_id
  on usage_match (tenant_id, subscription_id, charging_id, rating_group, from_at);

create table rating_counter (
  match_id uuid not null,
  tenant_id uuid not null,
  price_ref uuid not null,
  units bigint not null check (units >= 0),
  primary key (tenant_id, match_id, price_ref),
  foreign key (tenant_id, match_id) references usage_match (tenant_id, id)
);

create table unfunded_usage (
  id uuid not null,
  tenant_id uuid not null,
  reason varchar(8) not null check (reason in ('FUNDS', 'CAP', 'NO_LINE', 'NO_PRICE')),
  session_id uuid,
  match_id uuid,
  account_id uuid,
  subscriber_token bytea,
  rating_group int not null,
  units numeric(24, 6) not null check (units > 0),
  value_at_list numeric(19, 6),
  source_ref varchar(120) not null,
  rating_version int not null default 1,
  at timestamptz not null default now(),
  primary key (tenant_id, id),
  unique (tenant_id, source_ref, rating_group, reason, rating_version),
  check ((reason = 'NO_LINE') = (account_id is null)),
  check ((reason = 'NO_LINE') = (subscriber_token is not null))
);

create index charged_subscription_access on charged_subscription (tenant_id, access_ref)
  where access_ref is not null;
create index charged_subscription_supi_ended on charged_subscription (tenant_id, supi)
  where state = 'TERMINATED';

select enable_tenant_rls('tenant_key');
select enable_tenant_rls('charging_session');
select enable_tenant_rls('reservation');
select enable_tenant_rls('charging_operation');
select enable_tenant_rls('usage_container');
select enable_tenant_rls('usage_match');
select enable_tenant_rls('rating_counter');
select enable_tenant_rls('unfunded_usage');

grant execute on function network_client(varchar) to charging_app;
grant select, insert on tenant_key to charging_app;
grant select, insert, update on charging_session to charging_app;
grant select, insert, update (state) on reservation to charging_app;
grant select, insert on charging_operation to charging_app;
grant select, insert on usage_container to charging_app;
grant select, insert, update on usage_match to charging_app;
grant select, insert, update (units) on rating_counter to charging_app;
grant select, insert on unfunded_usage to charging_app;
