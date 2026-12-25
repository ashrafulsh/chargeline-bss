begin;

insert into tenant (id, slug, name, currency, zone, number_prefix)
values ('0197a000-0000-7000-8000-0000000000ff', 'load', 'Load', 'EUR', 'Europe/Berlin', 'LD')
on conflict do nothing;

select set_config('app.tenant_id', '0197a000-0000-7000-8000-0000000000ff', true);

insert into price_plan_snapshot (offering_version_id, tenant_id, content)
values ('0197a000-0000-7000-8000-00000000f001', '0197a000-0000-7000-8000-0000000000ff',
  '{"versionId":"0197a000-0000-7000-8000-00000000f001","code":"LD-1","name":"Load","allowances":[],
    "prices":[{"kind":"USAGE","ratingGroup":10,"unit":"BYTE","net":"0.001","gross":"0.0012",
      "stepUnits":102400,"minimumUnits":0,"taxCategory":"DEMO-STD","taxRate":"0.20"}]}')
on conflict do nothing;

create temporary table seeded on commit drop as
select n, uuidv7() as account, uuidv7() as line, uuidv7() as wallet, uuidv7() as allowance
  from generate_series(1, :lines) n
 where not exists (select from charging_account where tenant_id = '0197a000-0000-7000-8000-0000000000ff');

insert into charging_account (id, tenant_id, customer_id, kind, currency, zone, cycle_day, status, source_version)
select account, '0197a000-0000-7000-8000-0000000000ff', uuidv7(), 'PREPAID', 'EUR', 'Europe/Berlin', 1, 'OPEN', 1
  from seeded;

insert into charged_subscription (id, tenant_id, account_id, supi, msisdn, state, suspended, restriction, items, source_version)
select line, '0197a000-0000-7000-8000-0000000000ff', account, 'imsi-' || lpad(n::text, 15, '0'), '+888' || lpad(n::text, 9, '0'),
       'ACTIVE', false, 'NONE',
       jsonb_build_array(jsonb_build_object('itemId', line, 'role', 'MAIN', 'from', now() - interval '1 day',
         'offeringVersionId', '0197a000-0000-7000-8000-00000000f001')), 1
  from seeded;

insert into bucket (id, tenant_id, account_id, subscription_id, role, kind, unit, rating_groups, granted, priority,
  valid_from, valid_to, source, source_ref)
select wallet, '0197a000-0000-7000-8000-0000000000ff'::uuid, account, null::uuid, 'FUNDING', 'WALLET', 'MONEY', '{10,20,30,40,50}'::int[],
       20, 100, now() - interval '1 day', '9999-12-31T00:00:00Z'::timestamptz, 'ACCOUNT', account::text
  from seeded
union all
select allowance, '0197a000-0000-7000-8000-0000000000ff'::uuid, account, line, 'FUNDING', 'ALLOWANCE', 'BYTE', '{10}'::int[],
       (array[15728640, 1073741824, 10737418240])[1 + n % 3], 20, now() - interval '1 day', now() + interval '30 days',
       'PERIOD', line || ':2027-01-01:0'
  from seeded;

insert into balance_entry (tenant_id, bucket_id, kind, d_granted, ref_type, ref_id)
select b.tenant_id, b.id, 'GRANT', b.granted, 'BUCKET', b.id::text
  from bucket b
  join seeded s on b.id in (s.wallet, s.allowance);

commit;

vacuum analyze charging_account, charged_subscription, bucket, balance_entry;
