# A billing period is not closed for its invoices

## What people see

- "A billing period is not closed for its invoices" fires: a cut-off marker should have been sent more than 30 minutes ago and was not.
- The bill run of that period waits. Nobody is billed too little, and customers notice nothing yet.
- Every 10 seconds the log of charging says "A cut-off marker waits for ... seconds" with the oldest open transaction and the number of its backend.

A marker is sent when no older transaction is open and no older charge waits to be sent. See [late-usage.md](../domain/late-usage.md).

## Find the cause

```
docker logs chargeline-bss-charging-1 --since 15m 2>&1 | grep -E "cut-off marker|held rows"
docker exec chargeline-bss-postgres-1 psql -U postgres -d charging -c "select cycle_day, period_end, cut_at, hold_hours, written_at from cutoff_marker where sent_at is null"
docker exec chargeline-bss-postgres-1 psql -U postgres -c "select pid, datname, usename, application_name, state, xact_start, left(query, 80) as query from pg_stat_activity where backend_xid is not null order by xact_start limit 5"
docker exec chargeline-bss-postgres-1 psql -U postgres -c "select gid, prepared, database from pg_prepared_xacts"
docker exec chargeline-bss-postgres-1 psql -U postgres -d charging -c "select destination, count(*), min(created_at) from outbox_event where published_at is null and not held group by destination"
```

| Picture | Meaning | Go on with |
|---|---|---|
| a transaction is hours old | it may still write a charge, so the marker has to wait. All databases of the server count, not only `charging` | step 1 |
| a row in `pg_prepared_xacts` | a transaction was prepared and forgotten. Chargeline makes none | ask who made it, then step 1 |
| old unpublished rows in the outbox | Kafka does not take the charges | [messages-waiting.md](messages-waiting.md) |
| "held rows ... stay for now" | the totals of the marker took too long, or the database refused | the error under that line, then [database-pool-full.md](database-pool-full.md) |
| no line in the log and `written_at` far in the past | charging or its relay hangs | start charging again |

## Repair

1. Find out what the old transaction does and whom it belongs to. A backup or a migration may need its time. If nobody needs it, end it with its `pid`:

   ```
   docker exec chargeline-bss-postgres-1 psql -U postgres -c "select pg_terminate_backend(<pid>)"
   ```

   Its work is undone completely and has to be done again.
2. Do nothing else. The relay looks once a second and sends the marker by itself.

**Never set `held` to false by hand, and never write a marker by hand.** The marker would promise that all charges are there, and an invoice would miss some without a word.

## Afterwards

`cl_marker_wait_seconds` is 0, and `select count(*) from cutoff_marker where sent_at is null` in the database `charging` is 0. The bill run goes on by itself.
