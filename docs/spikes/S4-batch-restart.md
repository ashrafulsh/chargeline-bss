# S4: A killed bill run continues where it stopped

**Result: PASS, but a plain restart is not enough**, 2026-12-23

## Question

Does a partitioned Spring Batch 6.1 job with its state in PostgreSQL finish correctly when its process is killed and started again?

## Result

| Check | Pass mark | Measured |
|---|---|---|
| Killed at 40 % of 2,000 accounts, then started again | 2,000 results, no repeat, one job instance | 2,000, no repeat, one |
| Killed twice, the second time inside the last partition | the same | 2,000, no repeat, one |
| Tenant in the worker threads | the right one in every row | yes, row level security accepts every row |

## Method

A child JVM bills 2,000 accounts in 4 partitions with 3 workers and commits after every 10 accounts. The test kills it with SIGKILL when enough results are stored and starts it again with the same parameters. The result table has no unique key on purpose, so a repeated result would be stored and counted.

The starter is `spring-boot-starter-batch-jdbc`. The plain batch starter keeps the state in memory only.

## What we learned

- **A killed job stays `STARTED` for ever.** A plain start then fails with `JobExecutionAlreadyRunningException`. The process has to call `JobOperator.recover` for the last execution first.
- **`recover` cannot tell a dead process from a slow one.** So the process first takes an advisory lock in PostgreSQL with the id of the run. The database frees that lock when the process dies. A second process that starts while the first one lives does not get the lock, touches nothing and ends. This is a test of its own.
- The tenant does not reach worker threads by itself. `TenantTaskDecorator` hands it over. Taking the decorator out made the test fail. This was tried once by hand and is not part of the suite.
- The fallback, an own loop with `for update skip locked`, was not needed.

**Limit:** the lock lives as long as its database connection. If only that connection breaks while the workers go on, a second process can take the lock and both write. The bill run needs a unique key on its results as a second line.

The feature that builds the bill run takes over the order: lock, `recover`, start.

## Raw data

Three tests, green: `BatchRestartSpikeIT`, in [data/tests.txt](data/tests.txt). Versions are in [data/versions.txt](data/versions.txt). No load was measured, so there is no machine load to report.
