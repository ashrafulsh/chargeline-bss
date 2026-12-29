# Pricing past usage again

Use this when customers were charged with a wrong price, or when a job of this kind failed. What the job does is in [late-usage.md](../domain/late-usage.md).

## Before you start

- The offer needs a **new version** with the right price. Publish it first; a published version is never changed.
- One wrong charge needs no job: open "Usage" at the customer, open the charge and take it back.
- Two people are needed: one with `usage.correct` plans, another with `usage.correct.approve` approves.
- Invoices that were made stay as they are. The difference comes on the next one.

## Do it

1. Menu "Re-rating", "New job". Choose the version that was wrong, the version with the right price, the days and a reason.
2. Wait for the state "Compared". Compare the number of charges and the difference with what you expect. A number that is far off means a wrong day or a wrong version: leave the job and plan a new one.
3. The second person opens the job and approves it.

The job works in small steps. Customers can go on using their lines in the meantime.

## When it fails

```
docker exec chargeline-bss-postgres-1 psql -U postgres -d charging -c "select id, state, failure, old_sum, new_sum from rerating_job order by id desc limit 5"
```

| Reason | Meaning | Repair |
|---|---|---|
| 409 `session.open` | a session of that time is still running | plan the job for days that lie further back, or wait until the session has ended |
| the new version has no price | a group that was used is missing in it | publish a version that has it, plan a new job |
| the usage is too old | its allowance ended more than 90 days ago, or the approval came too late | plan a job with a later first day |
| nothing moves for minutes | the worker is stopped or its messages wait | [messages-waiting.md](messages-waiting.md) |

What a failed job had finished before stays done, each session as a whole. Plan a new job for the same days: it prices everything once more, and what is right already gets the same amounts again.

## Afterwards

The job says "Done" and its new sum. `select count(*) from verify_buckets()` in the database `charging` is 0. Pick one customer and look at the new charges under "Usage".
