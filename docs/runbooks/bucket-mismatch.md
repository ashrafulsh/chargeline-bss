# A balance does not add up

## What people see

- The alert "A balance does not add up" fires: `cl_bucket_faults` is above 0. With `what="balances"` read on here. With `what="unchecked_operators"` the check itself failed; the log says why, as a rule the database was away or too slow, and the next round is in an hour.
- The log of charging names the operator, the bucket and the fault.

Money or allowance of a customer may be wrong. Usage goes on; nothing is stopped by itself.

## The two faults

| Text | Meaning |
|---|---|
| `the entries do not add up to the bucket` | the bucket was changed without an entry, or an entry without the bucket |
| `more is used than there was` | the rule of the database was switched off or removed at some time |

The service cannot do either: it writes both in one statement and has no right to change an entry. Look first for a person who worked in the database, a restore of single tables, or a migration.

## Check

```
docker exec chargeline-bss-postgres-1 psql -U postgres -d charging -c "select * from verify_buckets()"
docker exec chargeline-bss-postgres-1 psql -U postgres -d charging -c "select * from bucket where id = '<bucket>'"
docker exec chargeline-bss-postgres-1 psql -U postgres -d charging -c "select id, kind, d_granted, d_used, d_reserved, ref_type, ref_id, at from balance_entry where bucket_id = '<bucket>' order by id"
```

Add up the three columns of the entries and compare them with the bucket. Each entry names its reason: a payment, a request, a charge or a reservation. For a wallet compare them also with the events of `charging.charge.v1`.

## Repair

1. Find out which side is right. As a rule it is the entries, because nobody can change one without the rights of the owner of the database.
2. Write down the bucket, both sums and the cause before you change anything.
3. If the entries are right, correct the bucket with the account locked. Use the user `postgres`: every other login, the owner of the tables too, sees no rows without an operator, and the repair would do nothing without a word.

```
docker exec -it chargeline-bss-postgres-1 psql -U postgres -d charging
begin;
select from charging_account where id = '<account>' for update;
update bucket b set granted = e.granted, used = e.used, reserved = e.reserved
  from (select sum(d_granted) as granted, sum(d_used) as used, sum(d_reserved) as reserved
          from balance_entry where bucket_id = '<bucket>') e
 where b.id = '<bucket>';
select * from verify_buckets();
commit;
```

The answers must be `SELECT 1` and `UPDATE 1`, and the check must no longer name the bucket. Otherwise write `rollback;`.

4. If an entry is missing, do not write it by hand. Give or take the difference as a change of the balance with a reason, so that it is approved, told to billing and recorded.

## Afterwards

The number falls to 0 with the next check, within an hour, or at once after a restart of charging.
