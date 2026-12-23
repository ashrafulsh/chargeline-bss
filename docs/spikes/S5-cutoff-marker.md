# S5: Billing knows when it has every charge

**Result: PASS**, 2026-12-23. Decision: [ADR-008](../adr/ADR-008.md)

## Question

Can billing be sure that it has every charge before a moment, while other transactions are still writing?

## Result

| Check | Pass mark | Measured |
|---|---|---|
| Rounds | 1,000 | 1,000, with 12,000 markers and 12,244 charges |
| Charge of an earlier transaction after the marker of its partition | 0 | **0** |
| Marker with a wrong count of the charges before it | 0 | **0** |

A marker waited 443 ms in the middle, 557 ms at p99 and 623 ms at most. The writers hold their transactions for up to 500 ms, so this is the time that the rule has to wait.

## Method

- 16 writers put charges into the outbox and keep each transaction open for 0 to 500 ms. One transaction in twenty rolls back.
- Two relays send the outbox to a Kafka topic with 12 partitions at the same time.
- Each round writes one marker for each partition at a random moment. The marker rule stands in ADR-008.
- At the end the test reads the whole topic and compares transaction ids and counts.

## Controls

- The same test with markers sent like any other row finds charges after their marker.
- Taking out either one of the two conditions of the rule made the test fail. This was tried once by hand, in a copy, and is not part of the suite. The feature that builds the relay needs a test for each condition.

## What we learned

- `pg_snapshot_xmin` looks at the whole PostgreSQL cluster, not only at charging. By the documentation of PostgreSQL, a forgotten transaction in another database that has written something holds the marker back too. This spike did not test that. Time limits on idle transactions and an alert for a late marker belong to the feature.
- The fallback, a fixed waiting time with a count comparison, was not needed.

## Limits

One PostgreSQL and one Kafka broker on one laptop. A broker that dies between send and commit causes a repeated event. That case is not part of this spike; the event backbone handles it with an inbox.

## Raw data

[data/s5/result.json](data/s5/result.json). This is one run of 1,000 rounds, not three, because the pass mark is a count and not a time. The machine load was not recorded. Versions are in [data/versions.txt](data/versions.txt), test counts in [data/tests.txt](data/tests.txt). Test: `CutoffMarkerSpikeIT`.
