begin;

create temporary table line (id uuid, account uuid, supi text, since timestamptz) on commit drop;
copy line from stdin;
insert into tenant (id, slug, name, currency, zone, number_prefix)
values ('0197a000-0000-7000-8000-0000000000ff', 'load', 'Load', 'EUR', 'Europe/Berlin', 'LD')
on conflict do nothing;

insert into usage_source (id, tenant_id, code, format, expected_every_minutes)
values ('0197a000-0000-7000-8000-00000000e001', '0197a000-0000-7000-8000-0000000000ff', 'LD-PGW-01', 'clg-csv-1', 1440)
on conflict do nothing;

insert into identifier_map (tenant_id, kind, value, valid_from, subscription_id, billing_account_id)
select '0197a000-0000-7000-8000-0000000000ff', 'SUPI', supi, since, id, account from line
on conflict do nothing;

commit;

vacuum analyze identifier_map;
