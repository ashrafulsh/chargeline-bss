# Quota stays with sessions that are silent

## What people see

- "Quota stays with a silent session" fires: a session has been silent for more than 4,200 seconds and still holds quota. A customer may be told that nothing is left although it is only held.
- "Many sessions end in silence" fires: more than 5 of 100 sessions ended without a word of the network. Nothing leaks then. The network lost contact with charging, or its own sessions die.
- "A clock differs from the database" fires: the time of charging or of the database is wrong by more than 5 seconds. The margin of a session is 300 seconds, so nothing ends too early yet.

A silent session gives its quota back 3,900 seconds after its last report, and the sweeper looks every 10 seconds. One session holds at most one grant for each rating group.

## Find the cause

```
docker exec chargeline-bss-postgres-1 psql -U postgres -d charging -c "select state, count(*), min(expires_at) from charging_session group by state"
docker logs chargeline-bss-charging-1 --since 15m 2>&1 | grep -E "silent sessions|ended in the next round"
```

| Picture | Meaning | Go on with |
|---|---|---|
| `min(expires_at)` of `OPEN` lies in the past, no line in the log | the sweeper is off or the instance hangs | is `SWEEPER_ENABLED` set to `false`? If not, start charging again |
| "is ended in the next round" for the same session again and again | something holds the row of its account | "Who holds an account" in [charging-latency.md](charging-latency.md) |
| "wait for the next round" | the database was away or too slow | [database-pool-full.md](database-pool-full.md) |
| many `EXPIRED`, nothing overdue | the network is silent | ask the people of the network function, look at its connection to port 21003 |

## Repair

The sweeper needs no help once its cause is gone: it ends everything that is overdue in its next round, 200 sessions at a time.

Never set the state of a session or the column `reserved` by hand. The balance would no longer match its entries.

## Afterwards

`cl_reserved_units_oldest_seconds` is below 3,910 and `select count(*) from verify_buckets()` in the database `charging` is 0. When the network reports an ended session later, its use is booked once and it gets no more quota.
