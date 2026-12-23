select 'overspent' as broken, count(*) as rows
from bucket
where granted - used - reserved < 0
union all
select 'reserved is not the sum of active reservations', count(*)
from bucket b
left join (
  select bucket_id, sum(units) as units from reservation where state = 'ACTIVE' group by bucket_id
) r on r.bucket_id = b.id
where b.reserved <> coalesce(r.units, 0)
union all
select 'used or reserved is not the sum of entries', count(*)
from bucket b
left join (
  select bucket_id, sum(d_used) as used, sum(d_reserved) as reserved from balance_entry group by bucket_id
) e on e.bucket_id = b.id
where b.used <> coalesce(e.used, 0) or b.reserved <> coalesce(e.reserved, 0)
union all
select 'charges are not the used units', count(*)
from (
  select (select coalesce(sum(units), 0) from charge) as charged,
    (select coalesce(sum(used), 0) from bucket) as used
) t
where charged <> used
union all
select 'charge without its event or the reverse', count(*)
from charge c
full join (select payload ->> 'charge' as id from outbox_event where type = 'charge.recorded') o
  on o.id = c.id::text
where o.id is null or c.id is null
