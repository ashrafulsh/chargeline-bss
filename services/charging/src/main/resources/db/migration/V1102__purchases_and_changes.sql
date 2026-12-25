create table purchase (
  order_item_id uuid not null,
  tenant_id uuid not null,
  account_id uuid not null,
  subscription_id uuid not null,
  state varchar(9) not null check (state in ('CHARGED', 'CANCELLED')),
  charge_id uuid,
  event_end timestamptz,
  created_at timestamptz not null default now(),
  primary key (tenant_id, order_item_id),
  check ((charge_id is null) = (event_end is null)),
  check (state = 'CANCELLED' or charge_id is not null)
);

create table balance_change_request (
  id uuid primary key,
  tenant_id uuid not null,
  account_id uuid not null,
  bucket_id uuid not null,
  amount numeric(24, 6) not null check (amount <> 0),
  reason_code varchar(15) not null
    check (reason_code in ('GOODWILL', 'SERVICE_FAILURE', 'WRONG_CHARGE', 'WRONG_CREDIT')),
  note varchar(500) not null check (note <> ''),
  state varchar(8) not null default 'PENDING' check (state in ('PENDING', 'APPROVED', 'REJECTED')),
  requested_by varchar(80) not null,
  requested_at timestamptz not null,
  decided_by varchar(80),
  decided_at timestamptz,
  foreign key (tenant_id, account_id) references charging_account (tenant_id, id),
  foreign key (tenant_id, bucket_id) references bucket (tenant_id, id),
  constraint balance_change_four_eyes check (decided_by is null or decided_by <> requested_by),
  check ((state = 'PENDING') = (decided_by is null)),
  check ((decided_by is null) = (decided_at is null))
);

create index balance_change_request_list on balance_change_request (tenant_id, id);
create index balance_change_request_waiting on balance_change_request (tenant_id, id)
  where state = 'PENDING';
create index balance_entry_of_bucket on balance_entry (tenant_id, bucket_id, id);

select enable_tenant_rls('purchase');
select enable_tenant_rls('balance_change_request');

grant select, insert, update (state) on purchase to charging_app;
grant select, insert, update (state, decided_by, decided_at) on balance_change_request to charging_app;
