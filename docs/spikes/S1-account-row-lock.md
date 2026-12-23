# S1: One locked account row stops double spend

**Result: PASS with the planned fallback, one SQL function per call. The first form, about fifteen statements per call, FAILED.** 2026-12-23. Decision: [ADR-002](../adr/ADR-002.md)

## Question

Can one PostgreSQL row lock per account stop double spend at the target rate, also when the database and the service are killed?

## Result

| Check | Pass mark | Measured |
|---|---|---|
| p99 at 350 calls a second | under 60 ms | 7.95, 7.87 and 7.99 ms, median **7.95 ms** |
| 700 calls a second for 60 s | no growing queue | 700 finished a second in all three runs, 4 to 5 calls in flight at the end |
| Broken totals in 10 kill rounds | 0 | **0** |
| Acknowledged grants missing after 10 kill rounds | 0 | **0** |
| 64 threads, one bucket of 15,728,640 bytes, each asks for 10,485,760 | at most 15,728,640 granted | exactly 15,728,640 in 20 of 20 rounds |
| 32 sessions settle at once and send every call twice | each use counted once | exact in 20 of 20 rounds |

| Run | Calls | p50 ms | p99 ms | p99.9 ms | Failed | Processor busy | Clock MHz |
|---|---|---|---|---|---|---|---|
| 350/s, run 1 | 21,000 | 4.17 | 7.95 | 30.24 | 0 | 20 % | 2,517 |
| 350/s, run 2 | 21,000 | 4.14 | 7.87 | 27.00 | 0 | 19 % | 2,529 |
| 350/s, run 3 | 21,000 | 4.14 | 7.99 | 27.88 | 0 | 19 % | 2,447 |
| 700/s, run 1 | 42,000 | 7.34 | 20.21 | 188.86 | 0 | 49 % | 1,839 |
| 700/s, run 2 | 42,000 | 7.22 | 12.55 | 27.30 | 0 | 51 % | 1,851 |
| 700/s, run 3 | 42,000 | 7.27 | 13.19 | 41.75 | 0 | 51 % | 1,799 |

Processor load and clock are the medians of the measured minute, for the whole laptop.

## The form that failed

The first form sent each step of a call as its own statement, about fifteen round trips under one lock. Its history, in order:

| Run | p99 at 350/s, ms | 700/s | Verdict |
|---|---|---|---|
| Client on the host, through the port proxy of Docker Desktop | 76, 212, 106 | not reached | fail |
| Client in a container beside PostgreSQL | 31, 25, 40 | no failed call, p99 149, 124, 106 ms | pass, without a margin |
| The same code again | 21, 66, 23 | 593 and 3,183 refused calls in runs 2 and 3 | fail |
| The same code, with a sampler beside it | 104, 79, 97 | 3,330, 3,745 and 3,969 refused calls | fail |
| One SQL function, with the same sampler | 21, 28, 30 | no refused call, p99 109, 79, 23 ms | pass |

The sampler looked at the machine and the database once a second. It ruled out a checkpoint and a queue at the lock. The processor was the limit: 91 % busy at 350/s, at 1,333 of its 4,600 MHz. This laptop limits its processor to 12 W when all cores work for longer than some seconds. A plain `openssl` run on all cores, without our software, showed the same clock. Those two readings were taken by hand and have no raw file. With the function the processor was 38 % busy in the same test.

So the first pass was luck. The plan names the way out for this case, and the pass marks stayed as they were.

The raw files of the first two runs were not kept. The other three are in [statements-full-run](data/s1/statements-full-run), [statements-sampled](data/s1/statements-sampled) and [function-sampled](data/s1/function-sampled).

## Method

- 300,000 accounts with their buckets. The tables are the ones planned for charging. The totals are checked by SQL after each run: no bucket overspent, `reserved` equals the active reservations, `used` equals the entries, every charge has its event.
- The client is a JVM on virtual threads with a pool of 24. It runs in a container beside PostgreSQL, like the service in the stack. Calls start at a constant rate, and the time counts from the moment a call was due.
- Every run starts with 20 seconds of warm-up at the same rate, counted apart. The load of the final runs did not push the clock down to 1,333 MHz. How the function behaves at a lower clock is shown by the runs with the sampler, which also met the mark.
- Sessions have ten calls. Accounts are picked with a skew, so some are much busier than others.
- PostgreSQL has `fsync` and `synchronous_commit` on and the memory limit of the stack.
- A kill round sends SIGKILL to PostgreSQL at a random moment, starts it again, waits for more acknowledged calls and then sends SIGKILL to the client. The client writes a grant to its file only after the commit.

## Controls

A test that cannot fail proves nothing, so the race and the kill test were also run in a broken form.

- With the lock taken after the settlement instead of first, the race for one bucket still passes, but the test with repeated calls fails. This was tried once by hand and is not part of the suite.
- Without `for update` in the function the same race grants more than the bucket holds.
- Without `for update`, but with the table check `granted - used - reserved >= 0`, the overspending call is refused. The check is a second line, not a replacement: the caller gets an error instead of a smaller grant.
- With `synchronous_commit = off` the kill test finds acknowledged grants missing. The kill test does see a loss when there is one.

## Attacks

- **Everybody on one account.** 24 calls at a time against one row: 264 calls a second, p50 93 ms, p99 366 ms, no failed call, no broken total. The limit of calls in flight per account in the charging feature rests on this number. With separate statements it was 131 a second, with 13 refused calls.
- **Caller clock five minutes ahead.** The service reads its own clock and never the time in the call, so this holds by construction. No row carries the time of the caller.

## What we learned

- **Round trips under the lock decide.** Each one costs processor time on both sides and keeps the account locked.
- The spike decides the grant inside SQL. The product wants that decision in Java, where the rules have their tests. A form with two round trips, one that locks and reads and one that writes and commits, was **not** measured here. The charging feature measures it before it builds on it.
- The function trusts that the session is open. The charging feature has to check that before it reserves anything.

## Limits

SIGKILL ends a process, not the machine. The operating system still holds what PostgreSQL gave it, so these rounds say nothing about a power cut. For that we rely on `fsync`. PostgreSQL was killed one to five seconds after the client was ready, always during its first seconds of load.

One laptop ran the client, the database and the desktop. The numbers say that the design is good enough here. They are not a sizing of a real system.

## Raw data

[data/s1](data/s1) holds one result and the load average before and after for each run, and processor load and clock for each second in `machine.txt`. Versions are in [data/versions.txt](data/versions.txt), test counts in [data/tests.txt](data/tests.txt). Tests: `BalanceRaceSpikeIT`, `BalanceLoadSpikeIT`.
