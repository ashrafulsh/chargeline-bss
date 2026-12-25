alter table order_task drop constraint order_task_kind_check;
alter table order_task add constraint order_task_kind_check
  check (kind in ('RESERVE_RESOURCES', 'CREATE_SUBSCRIPTION', 'COLLECT_PREPAID', 'NETWORK_ACTIVATE',
    'CONFIRM_ACTIVE', 'NETWORK_MODIFY', 'APPLY_CHANGE', 'APPLY_STATE', 'NETWORK_SET_STATE',
    'NETWORK_DEACTIVATE', 'CONFIRM_TERMINATED', 'RELEASE_RESOURCES', 'NOTIFY'));

create index order_task_to_ask_again on order_task (tenant_id, not_before)
  where not_before is not null and (state = 'RUNNING' or undo_state = 'OPEN');
