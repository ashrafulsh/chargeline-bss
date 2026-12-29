create index outbox_held on outbox_event (txid) where held and published_at is null;

create function held_payload(type text, tenant uuid, payload jsonb, txid xid8) returns jsonb
language sql as $$
  select payload
$$;
