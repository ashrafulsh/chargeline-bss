create table product_order (
  id uuid primary key,
  tenant_id uuid not null,
  row_version bigint not null default 1,
  number varchar(20) collate "C",
  customer_id uuid not null,
  billing_account_id uuid not null,
  channel varchar(9) not null check (channel in ('STAFF', 'SELF_CARE', 'PARTNER')),
  state varchar(22) not null default 'DRAFT'
    check (state in ('DRAFT', 'ACKNOWLEDGED', 'REJECTED', 'HELD', 'IN_PROGRESS', 'COMPLETED',
      'PARTIAL', 'FAILED', 'CANCELLED', 'ASSESSING_CANCELLATION', 'PENDING_CANCELLATION')),
  hold_reason varchar(10) check (hold_reason in ('CREDIT')),
  price_preview jsonb,
  external_ref varchar(120) collate "C",
  created_by varchar(80),
  created_at timestamptz not null,
  changed_at timestamptz not null,
  submitted_at timestamptz,
  completed_at timestamptz,
  unique (tenant_id, id),
  unique (tenant_id, number),
  unique (tenant_id, channel, external_ref),
  foreign key (tenant_id, customer_id) references customer (tenant_id, id),
  foreign key (tenant_id, billing_account_id) references billing_account (tenant_id, id),
  check ((state = 'HELD') = (hold_reason is not null)),
  check ((state = 'DRAFT') = (submitted_at is null)),
  check (state = 'DRAFT' or number is not null)
);

create index product_order_by_state on product_order (tenant_id, state, id);
create index product_order_of_account on product_order (tenant_id, billing_account_id, id);
create index product_order_of_customer on product_order (tenant_id, customer_id, id);
create index product_order_open on product_order (tenant_id, billing_account_id)
  where state in ('ACKNOWLEDGED', 'HELD', 'IN_PROGRESS', 'ASSESSING_CANCELLATION',
    'PENDING_CANCELLATION');
create index product_order_left on product_order (tenant_id, changed_at) where state = 'DRAFT';

create table product_order_item (
  id uuid primary key,
  tenant_id uuid not null,
  order_id uuid not null,
  line_no smallint not null check (line_no between 1 and 50),
  action varchar(9) not null check (action in ('ADD', 'MODIFY', 'DELETE', 'NO_CHANGE', 'SET_STATE')),
  target_state jsonb,
  offering_version_id uuid,
  subscription_id uuid,
  msisdn_id uuid,
  sim_card_id uuid,
  access_ref varchar(40) collate "C",
  change_when varchar(10) not null default 'NOW'
    check (change_when in ('NOW', 'NEXT_CYCLE', 'ON_DATE')),
  change_on date,
  starts_at timestamptz,
  state varchar(9) not null default 'DRAFT'
    check (state in ('DRAFT', 'OPEN', 'DONE', 'FAILED', 'CANCELLED')),
  unique (tenant_id, id),
  unique (tenant_id, order_id, line_no),
  foreign key (tenant_id, order_id) references product_order (tenant_id, id) on delete cascade,
  foreign key (tenant_id, offering_version_id) references offering_version (tenant_id, id),
  foreign key (tenant_id, subscription_id) references subscription (tenant_id, id),
  foreign key (tenant_id, msisdn_id) references msisdn (tenant_id, id),
  foreign key (tenant_id, sim_card_id) references sim_card (tenant_id, id),
  check ((action = 'SET_STATE') = (target_state is not null)),
  check ((change_when = 'ON_DATE') = (change_on is not null))
);

create unique index product_order_item_one_access on product_order_item (tenant_id, access_ref)
  where state = 'OPEN';

create table order_task (
  id uuid primary key,
  tenant_id uuid not null,
  order_id uuid not null,
  item_id uuid not null,
  place smallint not null,
  kind varchar(20) not null check (kind in ('RESERVE_RESOURCES', 'CREATE_SUBSCRIPTION',
    'NETWORK_ACTIVATE', 'CONFIRM_ACTIVE', 'NETWORK_MODIFY', 'APPLY_CHANGE', 'APPLY_STATE',
    'NETWORK_SET_STATE', 'NETWORK_DEACTIVATE', 'CONFIRM_TERMINATED', 'RELEASE_RESOURCES',
    'NOTIFY')),
  state varchar(11) not null check (state in ('PENDING', 'READY', 'RUNNING', 'DONE', 'FAILED',
    'SKIPPED', 'COMPENSATED')),
  depends_on uuid[] not null default '{}',
  attempts int not null default 0,
  last_error varchar(200),
  external_ref varchar(120),
  started_at timestamptz,
  finished_at timestamptz,
  unique (tenant_id, order_id, place),
  foreign key (tenant_id, order_id) references product_order (tenant_id, id),
  foreign key (tenant_id, item_id) references product_order_item (tenant_id, id)
);

create index order_task_of_item on order_task (tenant_id, item_id);

create table open_line_order (
  tenant_id uuid not null,
  subscription_id uuid not null,
  mode varchar(7) not null check (mode in ('RUNNING', 'WAITING')),
  order_id uuid not null,
  primary key (tenant_id, subscription_id, mode),
  foreign key (tenant_id, subscription_id) references subscription (tenant_id, id),
  foreign key (tenant_id, order_id) references product_order (tenant_id, id)
);

create index open_line_order_of_order on open_line_order (tenant_id, order_id);

create table account_receivable_view (
  tenant_id uuid not null,
  billing_account_id uuid not null,
  open_amount numeric(19, 6) not null,
  overdue_amount numeric(19, 6) not null,
  oldest_due date,
  currency varchar(3) not null,
  last_event_at timestamptz not null,
  primary key (tenant_id, billing_account_id)
);

alter table billing_account add column cycle_from date;

alter table msisdn drop constraint msisdn_check;
alter table msisdn drop constraint msisdn_check1;
alter table msisdn add constraint msisdn_held_by_somebody
  check ((state = 'RESERVED') = (reserved_by is not null));
alter table msisdn add constraint msisdn_hold_ends
  check (reserved_until is null or state = 'RESERVED');

alter table sim_card add column reserved_until timestamptz;
alter table sim_card add column reserved_by varchar(80);
alter table sim_card add constraint sim_card_held_by_somebody
  check ((state = 'RESERVED') = (reserved_by is not null));
alter table sim_card add constraint sim_card_hold_ends
  check (reserved_until is null or state = 'RESERVED');
create index sim_card_reserved on sim_card (tenant_id, reserved_until) where state = 'RESERVED';

alter table subscription
  add column sent_seq bigint not null default 0,
  add column sent_barred varchar(8) not null default 'NONE'
    check (sent_barred in ('NONE', 'OUTGOING', 'ALL')),
  add column net_seq bigint not null default 0,
  add column net_barred varchar(8) not null default 'NONE'
    check (net_barred in ('NONE', 'OUTGOING', 'ALL'));

alter table subscription no force row level security;
update subscription
   set sent_barred = 'ALL', net_barred = 'ALL'
 where cardinality(suspension_reasons) > 0;
alter table subscription force row level security;

select enable_tenant_rls('product_order');
select enable_tenant_rls('product_order_item');
select enable_tenant_rls('order_task');
select enable_tenant_rls('open_line_order');
select enable_tenant_rls('account_receivable_view');

grant select, insert, update, delete on product_order to commerce_app;
grant select, insert, update, delete on product_order_item to commerce_app;
grant select, insert, update on order_task to commerce_app;
grant select, insert, update, delete on open_line_order to commerce_app;
grant select, insert, update on account_receivable_view to commerce_app;
