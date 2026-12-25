create table charging_account (
  id uuid not null,
  tenant_id uuid not null,
  customer_id uuid not null,
  kind varchar(8) not null check (kind in ('POSTPAID', 'PREPAID')),
  currency char(3) not null,
  zone varchar(64) not null,
  cycle_day int not null check (cycle_day between 1 and 31),
  next_cycle_day int check (next_cycle_day between 1 and 31),
  next_cycle_from date,
  cycle_from date,
  credit_limit numeric(19, 6) check (credit_limit >= 0),
  status varchar(13) not null check (status in ('OPEN', 'FINAL_BILLING', 'CLOSED')),
  source_version bigint not null,
  open_sessions int not null default 0 check (open_sessions >= 0),
  renew_at timestamptz,
  created_at timestamptz not null default now(),
  primary key (tenant_id, id),
  check ((next_cycle_day is null) = (next_cycle_from is null)),
  check ((kind = 'POSTPAID') = (credit_limit is not null))
);

create index charging_account_due on charging_account (tenant_id, renew_at, id)
  where renew_at is not null;

create table charged_subscription (
  id uuid not null,
  tenant_id uuid not null,
  account_id uuid not null,
  supi varchar(20) collate "C",
  msisdn varchar(16) collate "C",
  access_ref varchar(40) collate "C",
  state varchar(17) not null
    check (state in ('ACTIVE', 'SUSPENDED', 'PENDING_TERMINATE', 'TERMINATED')),
  suspended boolean not null,
  restriction varchar(15) not null check (restriction in ('NONE', 'OUTGOING_BARRED')),
  items jsonb not null,
  source_version bigint not null,
  created_at timestamptz not null default now(),
  primary key (tenant_id, id),
  foreign key (tenant_id, account_id) references charging_account (tenant_id, id),
  check ((supi is null) = (msisdn is null)),
  check ((supi is null) <> (access_ref is null))
);

create unique index charged_subscription_supi on charged_subscription (tenant_id, supi)
  where state <> 'TERMINATED';
create unique index charged_subscription_msisdn on charged_subscription (tenant_id, msisdn)
  where state <> 'TERMINATED';
create index charged_subscription_of_account on charged_subscription (tenant_id, account_id, id);

create table price_plan_snapshot (
  offering_version_id uuid not null,
  tenant_id uuid not null,
  content jsonb not null,
  created_at timestamptz not null default now(),
  primary key (tenant_id, offering_version_id)
);

create table allowance_period (
  tenant_id uuid not null,
  subscription_id uuid not null,
  item_ref uuid not null,
  period_start date not null,
  period_end date not null,
  state varchar(6) not null check (state in ('OPEN', 'UNPAID', 'VOID')),
  created_at timestamptz not null default now(),
  primary key (tenant_id, subscription_id, item_ref, period_start),
  foreign key (tenant_id, subscription_id) references charged_subscription (tenant_id, id),
  check (period_start < period_end)
);

create table bucket (
  id uuid primary key,
  tenant_id uuid not null,
  account_id uuid not null,
  subscription_id uuid,
  role varchar(7) not null check (role in ('FUNDING', 'LIMIT')),
  kind varchar(9) not null check (kind in ('ALLOWANCE', 'WALLET', 'CREDIT', 'CAP')),
  unit varchar(7) not null check (unit in ('BYTE', 'SECOND', 'MESSAGE', 'MONEY')),
  lifted_at timestamptz,
  rating_groups int[] not null check (cardinality(rating_groups) > 0),
  granted numeric(24, 6) not null default 0,
  used numeric(24, 6) not null default 0,
  reserved numeric(24, 6) not null default 0,
  priority int not null,
  valid_from timestamptz not null,
  valid_to timestamptz not null,
  source varchar(10) not null check (source in ('ACCOUNT', 'PERIOD', 'CREDIT')),
  source_ref varchar(120) not null,
  created_at timestamptz not null default now(),
  unique (tenant_id, id),
  unique (tenant_id, source, source_ref),
  foreign key (tenant_id, account_id) references charging_account (tenant_id, id),
  foreign key (tenant_id, subscription_id) references charged_subscription (tenant_id, id),
  constraint bucket_not_overspent check (role = 'LIMIT' or granted - used - reserved >= 0),
  constraint bucket_not_negative check (used >= 0 and reserved >= 0),
  check ((role = 'FUNDING') = (kind in ('ALLOWANCE', 'WALLET'))),
  check ((unit = 'MONEY') = (kind <> 'ALLOWANCE')),
  check (role = 'LIMIT' or lifted_at is null),
  check (valid_from <= valid_to)
) with (fillfactor = 80);

create index bucket_of_account on bucket (tenant_id, account_id, valid_to);

create table balance_entry (
  id bigint generated always as identity primary key,
  tenant_id uuid not null,
  bucket_id uuid not null,
  kind varchar(20) not null,
  d_granted numeric(24, 6) not null default 0,
  d_used numeric(24, 6) not null default 0,
  d_reserved numeric(24, 6) not null default 0,
  ref_type varchar(20) not null,
  ref_id varchar(120) not null,
  txid xid8 not null default pg_current_xact_id(),
  at timestamptz not null default now(),
  unique (tenant_id, bucket_id, kind, ref_type, ref_id),
  foreign key (tenant_id, bucket_id) references bucket (tenant_id, id)
);

create unique index balance_entry_payment on balance_entry (tenant_id, ref_id)
  where ref_type = 'PAYMENT';
create index balance_entry_txid on balance_entry (tenant_id, txid);

create table charge (
  id uuid not null,
  tenant_id uuid not null,
  source varchar(8) not null
    check (source in ('SESSION', 'EVENT', 'RECORD', 'RENEWAL', 'PURCHASE', 'REVERSAL')),
  source_ref varchar(120) not null,
  match_id uuid,
  rating_version int not null default 1,
  account_id uuid not null,
  subscription_id uuid not null,
  rating_group int,
  event_start timestamptz not null,
  event_end timestamptz not null,
  units numeric(24, 6) not null default 0,
  allowance_units numeric(24, 6) not null default 0,
  money_units numeric(24, 6) not null default 0,
  billed_units numeric(24, 6) not null default 0,
  net numeric(19, 6) not null,
  tax numeric(19, 6) not null,
  gross numeric(19, 6) not null,
  currency char(3) not null,
  offering_version_id uuid not null,
  tax_category varchar(20) not null,
  period_start date not null,
  explanation jsonb not null,
  reverses uuid,
  txid xid8 not null default pg_current_xact_id(),
  created_at timestamptz not null default now(),
  primary key (tenant_id, id, event_end),
  unique (tenant_id, source, source_ref, rating_version, event_end),
  check (gross = net + tax),
  check ((source = 'REVERSAL') = (reverses is not null)),
  check (event_start <= event_end)
) partition by range (event_end);

create index charge_match on charge (tenant_id, match_id);
create index charge_of_account on charge (tenant_id, account_id, event_end desc, id);

select ensure_month_partitions('charge', (now() - interval '4 months')::date, (now() + interval '3 months')::date);

create function verify_buckets() returns table (bucket_id uuid, fault text)
language sql stable set search_path = public, pg_temp as $$
  select b.id, 'the entries do not add up to the bucket'
    from bucket b
    left join (
      select e.bucket_id, sum(e.d_granted) as granted, sum(e.d_used) as used, sum(e.d_reserved) as reserved
        from balance_entry e
       group by e.bucket_id) e on e.bucket_id = b.id
   where (b.granted, b.used, b.reserved)
      is distinct from (coalesce(e.granted, 0), coalesce(e.used, 0), coalesce(e.reserved, 0))
  union all
  select b.id, 'more is used than there was'
    from bucket b
   where (b.role = 'FUNDING' and b.granted - b.used - b.reserved < 0) or b.used < 0 or b.reserved < 0
$$;

select enable_tenant_rls('charging_account');
select enable_tenant_rls('charged_subscription');
select enable_tenant_rls('price_plan_snapshot');
select enable_tenant_rls('allowance_period');
select enable_tenant_rls('bucket');
select enable_tenant_rls('balance_entry');
select enable_tenant_rls('charge');

grant select, insert, update on charging_account to charging_app;
grant select, insert, update on charged_subscription to charging_app;
grant select, insert on price_plan_snapshot to charging_app;
grant select, insert, update on allowance_period to charging_app;
grant select, insert, update (granted, used, reserved, valid_to, lifted_at) on bucket to charging_app;
grant select, insert on balance_entry to charging_app;
grant select, insert on charge to charging_app;
