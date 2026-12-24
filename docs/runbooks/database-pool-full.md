# Work waits for the database

## What people see

- Pages get slow, then answer that the service does not answer.
- The alert "Work waits for the database" names the service. All its connections were in use for two minutes, and more requests waited. A request that gets none within two seconds fails.

## Find the cause

Look at the dashboard "Database pools".

| Picture | Meaning |
|---|---|
| connections are held for long | one kind of query is slow, or a transaction waits for a lock |
| connections are held as short as ever, but all are in use | more work than usual |
| connections of all services grow at the same time | PostgreSQL itself is slow |

What runs and what waits for whom, now:

```
docker exec chargeline-bss-postgres-1 psql -U postgres -c "select pid, datname, state, wait_event_type, now() - xact_start as since, pg_blocking_pids(pid) as waits_for, left(query, 80) as query from pg_stat_activity where xact_start is not null order by xact_start"
```

## Repair

- One transaction blocks the others: find out what it does before anything else. `select pg_cancel_backend(<pid>)` ends its statement; the work is rolled back and its caller gets an error. Do this only if the wait does more harm than that.
- One slow query: the trace of a slow request shows it. It needs an index or a smaller question, not a larger pool.
- More work than usual: it ends when the work ends. A larger pool helps only while PostgreSQL still has free capacity.

Do not restart the service first. That hides the cause, and the transactions are rolled back all the same.

## Afterwards

The number of waiting threads is back to 0, and nothing in the list above is older than a few seconds.
