# Charging answers too slowly or fails

## What people see

- Data stops for some seconds or calls end early. A network function that gets no answer in time applies its own rule: prepaid sessions end, postpaid sessions go on.
- The alert "Charging fails" or "Charging is slow" fires. Both compare with the target over 30 days: 99.95 of 100 calls without a status of 500 or more, and 99 of 100 calls within 100 ms. They fire when the allowed share is used up 14 times too fast for an hour, or 6 times too fast for six hours.

Nothing is lost. A call that failed changed nothing, and the network sends its use again.

## Find the cause

Open the dashboard "Charging".

| Picture | Meaning | Go on with |
|---|---|---|
| many answers 429, normal times | one account or the whole port has too many calls at once | "Everything on one account" |
| 503 | PostgreSQL cannot be reached, or the pool is empty | [database-pool-full.md](database-pool-full.md) |
| waiting for the lock takes long | something holds the row of an account | "Who holds an account" |
| slow since a start | the first minutes after a start are slower: charging practises before it reports ready, but Java goes on compiling its code under load | wait three minutes |
| everything is slow, also other services | the machine or PostgreSQL has no processor time left | `docker stats`, then the list below |

### Everything on one account

```
docker exec chargeline-bss-postgres-1 psql -U postgres -d charging -c "select account_id, count(*) from charging_session where last_request_at > now() - interval '5 minutes' group by 1 order by 2 desc limit 5"
```

At most 8 calls of one account run at once in each instance, others get 429 after 100 ms. That is meant: it protects the other customers. A shared allowance with hundreds of lines can reach it.

### Who holds an account

```
docker exec chargeline-bss-postgres-1 psql -U postgres -c "select pid, usename, now() - xact_start as since, pg_blocking_pids(pid) as waits_for, left(query, 80) as query from pg_stat_activity where datname = 'charging' and xact_start is not null order by xact_start"
```

A call waits 250 ms for the lock and then gets 429. A person at `psql` with an open transaction is the usual cause.

## Repair

- Close the transaction that holds the row: `select pg_cancel_backend(<pid>)`.
- PostgreSQL has too little processor time: stop work that can wait, such as a bill run or an import.
- Charging itself is broken after a new version: go back to the version before. If it has to be taken off the network at once, set `NCHF_ENABLED=false` and start it again. The network functions then apply their own rule, and the use comes later as reports or files.

Do not raise the number of calls at once. The limit is lower than the pool on purpose, so that the console keeps working.

## Afterwards

The alert ends when the share is normal again. `select count(*) from verify_buckets()` in the database `charging` is 0. Sessions that the network gave up show "Running" until they expire, then "Never ended".
