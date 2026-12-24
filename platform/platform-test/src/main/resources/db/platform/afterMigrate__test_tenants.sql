insert into tenant (id, slug, name, currency, zone, status, number_prefix) values
  ('0197a000-0000-7000-8000-00000000000a', 'larkfield', 'Larkfield Mobile', 'EUR', 'Europe/Berlin', 'ACTIVE', 'LK'),
  ('0197a000-0000-7000-8000-00000000000b', 'quillon', 'Quillon', 'USD', 'America/New_York', 'ACTIVE', 'QW'),
  ('0197a000-0000-7000-8000-00000000000c', 'closed', 'Closed operator', 'EUR', 'Europe/Berlin', 'CLOSED', 'CL')
on conflict do nothing;
