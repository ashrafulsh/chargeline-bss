alter table order_task
  add column command_state varchar(12)
    check (command_state in ('SENT', 'ASKED', 'DONE', 'OLDER', 'REFUSED')),
  add column try_no int not null default 1,
  add column command jsonb,
  add column undo_no int not null default 0,
  add column undo_state varchar(5) check (undo_state in ('OPEN', 'DONE', 'CASE')),
  add column undo_command jsonb,
  add column not_before timestamptz,
  add column failures int not null default 0,
  add column tries jsonb not null default '[]';

alter table order_task add constraint order_task_of_tenant unique (tenant_id, id);

create index order_task_ready on order_task (tenant_id, id) where state = 'READY';
create index order_task_waiting on order_task (tenant_id, not_before)
  where state = 'PENDING' and not_before is not null;

create table fallout_case (
  id uuid primary key,
  tenant_id uuid not null,
  row_version bigint not null default 1,
  order_id uuid not null,
  task_id uuid not null,
  code varchar(20) not null check (code in ('NET-409-NUMBER', 'NET-409-SIM', 'NET-422-PROFILE',
    'TECH-EXHAUSTED', 'LINE-BUSY', 'STATE-MISMATCH')),
  compensation boolean not null default false,
  state varchar(8) not null default 'OPEN' check (state in ('OPEN', 'ASSIGNED', 'RESOLVED')),
  assignee varchar(80),
  due_at timestamptz not null,
  repair varchar(13) check (repair in ('RETRY', 'CHANGE_NUMBER', 'CHANGE_SIM', 'MARK_DONE',
    'ROLL_BACK')),
  repair_reason varchar(500),
  reference varchar(120),
  opened_at timestamptz not null,
  resolved_at timestamptz,
  unique (tenant_id, id),
  foreign key (tenant_id, order_id) references product_order (tenant_id, id),
  foreign key (tenant_id, task_id) references order_task (tenant_id, id),
  check ((state = 'RESOLVED') = (resolved_at is not null)),
  check (state <> 'ASSIGNED' or assignee is not null),
  check (repair is distinct from 'MARK_DONE' or (reference is not null and repair_reason is not null))
);

create unique index fallout_case_one_open on fallout_case (tenant_id, task_id)
  where state <> 'RESOLVED';
create index fallout_case_queue on fallout_case (tenant_id, due_at, id) where state <> 'RESOLVED';
create index fallout_case_of_order on fallout_case (tenant_id, order_id);

select enable_tenant_rls('fallout_case');
grant select, insert, update on fallout_case to commerce_app;
