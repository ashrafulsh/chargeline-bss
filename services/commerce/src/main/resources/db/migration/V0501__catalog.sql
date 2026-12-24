create table product_offering (
  id uuid primary key,
  tenant_id uuid not null,
  code varchar(30) not null check (code ~ '^[A-Z0-9]+(-[A-Z0-9]+)*$'),
  kind varchar(10) not null check (kind in ('POSTPAID', 'PREPAID', 'ADDON', 'BROADBAND')),
  created_at timestamptz not null default now(),
  unique (tenant_id, id),
  unique (tenant_id, code)
);

create table offering_version (
  id uuid primary key,
  tenant_id uuid not null,
  offering_id uuid not null,
  version_no int not null check (version_no > 0),
  state varchar(10) not null default 'DRAFT' check (state in ('DRAFT', 'PUBLISHED', 'RETIRED')),
  row_version bigint not null default 1,
  name varchar(80) not null,
  description varchar(500) not null,
  speed_profile varchar(20),
  sellable_from timestamptz,
  sellable_to timestamptz,
  channels text[] not null check (channels <@ array['STAFF', 'SELF_CARE', 'PARTNER']),
  segments text[] not null check (segments <@ array['CONSUMER', 'BUSINESS']),
  requires_codes text[] not null,
  published_by varchar(80),
  published_at timestamptz,
  retired_at timestamptz,
  created_at timestamptz not null default now(),
  unique (tenant_id, id),
  unique (tenant_id, offering_id, version_no),
  foreign key (tenant_id, offering_id) references product_offering (tenant_id, id),
  check (state = 'DRAFT'
    or (sellable_from is not null and published_by is not null and published_at is not null)),
  check ((state = 'RETIRED') = (retired_at is not null))
);

create unique index offering_version_one_draft
  on offering_version (tenant_id, offering_id) where state = 'DRAFT';
create index offering_version_on_sale
  on offering_version (tenant_id, sellable_from) where state = 'PUBLISHED';

create table offering_price (
  id uuid primary key,
  tenant_id uuid not null,
  offering_version_id uuid not null,
  kind varchar(10) not null check (kind in ('RECURRING', 'ONE_TIME', 'USAGE')),
  rating_group int,
  unit varchar(10) check (unit in ('BYTE', 'SECOND', 'MESSAGE')),
  price_per_step numeric(19, 6) not null check (price_per_step >= 0),
  step_units bigint check (step_units > 0),
  minimum_units bigint check (minimum_units >= 0),
  currency char(3) not null,
  tax_category varchar(20) not null,
  unique nulls not distinct (tenant_id, offering_version_id, kind, rating_group),
  foreign key (tenant_id, offering_version_id)
    references offering_version (tenant_id, id) on delete cascade,
  check (num_nonnulls(rating_group, unit, step_units, minimum_units)
    = case kind when 'USAGE' then 4 else 0 end)
);

create table offering_allowance (
  id uuid primary key,
  tenant_id uuid not null,
  offering_version_id uuid not null,
  position int not null,
  rating_groups int[] not null check (cardinality(rating_groups) > 0),
  unit varchar(10) not null check (unit in ('BYTE', 'SECOND', 'MESSAGE')),
  amount numeric(24, 6) not null check (amount > 0),
  validity varchar(12) not null check (validity in ('CYCLE', 'ADDON_CYCLE')),
  priority int not null,
  shareable boolean not null,
  stop_when_empty boolean not null,
  unique (tenant_id, offering_version_id, position),
  foreign key (tenant_id, offering_version_id)
    references offering_version (tenant_id, id) on delete cascade
);

create function offering_version_frozen() returns trigger
language plpgsql as $$
declare
  may_change constant text[] := array['state', 'sellable_to', 'retired_at', 'row_version'];
begin
  if tg_op = 'INSERT' then
    if new.state <> 'DRAFT' then
      raise exception 'a version starts as a draft' using errcode = 'restrict_violation';
    end if;
    return new;
  end if;
  if tg_op = 'DELETE' then
    if old.state <> 'DRAFT' then
      raise exception 'version is frozen' using errcode = 'restrict_violation';
    end if;
    return old;
  end if;
  if (old.id, old.tenant_id, old.offering_id, old.version_no)
      is distinct from (new.id, new.tenant_id, new.offering_id, new.version_no) then
    raise exception 'version is frozen' using errcode = 'restrict_violation';
  end if;
  if old.state = 'DRAFT' and new.state <> 'RETIRED' then
    return new;
  end if;
  if old.state = 'PUBLISHED'
      and new.state <> 'DRAFT'
      and to_jsonb(new) - may_change = to_jsonb(old) - may_change
      and (new.sellable_to is not distinct from old.sellable_to
        or new.sellable_to < coalesce(old.sellable_to, 'infinity')) then
    return new;
  end if;
  raise exception 'version is frozen' using errcode = 'restrict_violation';
end
$$;

create trigger offering_version_frozen
  before insert or update or delete on offering_version
  for each row execute function offering_version_frozen();

create function offering_terms_frozen() returns trigger
language plpgsql as $$
declare
  version_state text;
begin
  for version_state in
    select v.state
      from offering_version v
     where (v.tenant_id, v.id) in (
             (old.tenant_id, old.offering_version_id), (new.tenant_id, new.offering_version_id))
       for share
  loop
    if version_state <> 'DRAFT' then
      raise exception 'version is frozen' using errcode = 'restrict_violation';
    end if;
  end loop;
  return coalesce(new, old);
end
$$;

create trigger offering_price_frozen
  before insert or update or delete on offering_price
  for each row execute function offering_terms_frozen();
create trigger offering_allowance_frozen
  before insert or update or delete on offering_allowance
  for each row execute function offering_terms_frozen();

select enable_tenant_rls('product_offering');
select enable_tenant_rls('offering_version');
select enable_tenant_rls('offering_price');
select enable_tenant_rls('offering_allowance');

grant select, insert, delete on product_offering to commerce_app;
grant select, insert, update, delete on offering_version to commerce_app;
grant select, insert, update, delete on offering_price to commerce_app;
grant select, insert, update, delete on offering_allowance to commerce_app;
