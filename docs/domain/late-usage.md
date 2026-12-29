# Usage from files, late usage and corrections

Usage reaches charging in two ways: live from the network, and later as records in files. A record is priced with the same code and the same rules as a live report. This page says what is special about it: when it is late, how a period is closed for its invoices, and how a charge is corrected.

## From a record to a charge

`RecordConsumer` reads `mediation.usage.v1`. Records of one account are priced together, at most 50 in one transaction, and four accounts at a time.

1. The key of the record is known already: nothing happens. A topic can be read again from any point.
2. The record finds its `usage_match` row, and only what is missing there is charged. See "Live and in a file" in [charging.md](charging.md).
3. The price is that of the offer the line had **at the end of the use**, not today.
4. The allowance is that of the period the use belongs to, even when that period is over. What is left in it still pays.
5. A record costs nothing extra because its line is suspended now. The use happened.

| What stands in the way | What happens |
|---|---|
| the wallet is empty, or a cap is reached that nobody lifted | the use goes to [`unfunded_usage`](caps.md) and is never charged later |
| the credit limit is passed | the use is charged and billed. The limit only stops new grants |
| the offer has no price for the group | `unfunded_usage` with `NO_PRICE` |
| the account is busy | the record is tried again for a few seconds and then waits. Nothing is lost |
| the line or the version of its offer is not known here yet | the partition stops and waits for the event that brings it. See [strict-consumer-stopped.md](../runbooks/strict-consumer-stopped.md) |

`chargeline.records.enabled=false` stops the reader. Records then wait in the topic, which keeps them for 14 days.

## Which period a use belongs to

The period in which the use **ended**, in the time zone of the operator. A call from 23:50 to 00:10 belongs to the new period. The charge carries the end of its period as `periodEnd`, and that never changes.

## The cut-off

Files arrive after the use, so an invoice waits. Each operator has a hold (`usage_hold_hours`, 6 by default, 0 to 72). At midnight plus the hold, charging writes one `cutoff.reached` event into **every** partition of `charging.charge.v1`.

The event promises: every charge of an earlier transaction stands before it in its partition. The relay therefore sends it only when

- no transaction that began earlier is still open, and
- no charge of an earlier transaction is still waiting to be sent.

It never holds up other events. A reader that has the event from all partitions has all charges of the period, and `chargeCount` and `netSum` let it prove that.

## Late or not

A charge is late when its transaction number is **higher** than that of the cut-off of its period. Not the clock decides, and not the place in the topic, so two readers always agree.

| Hold of 6 hours, period ends 1 February 00:00 | |
|---|---|
| used 31 January 23:00, priced 1 February 04:00 | on the invoice of January |
| used 31 January 23:00, priced 1 February 09:00 | late: on the next invoice, with the price and the allowance of January |

An invoice that was made is never changed.

## Taking a charge back

`POST /charges/{id}/reverse` with a reason, by a person with `usage.correct`. A new charge with the source `REVERSAL` carries the same amounts with a minus. The old one stays.

- Allowance, wallet, caps and credit limit get back exactly what the charge took from them, by its own explanation. A balance that ended more than 90 days ago gets nothing back.
- A charge can be taken back once, the second try gives 409 `charge.reversed`. Only charges for usage can, others give 409 `charge.not-usage`.
- What the session uses later costs what it would have cost anyway.

## Pricing again

When a price was wrong, `POST /rerating-jobs` prices past usage again: for up to 100 accounts, or for everybody on one version of an offer, and at most 90 days back.

```
PLANNED -> COMPARED -> APPROVED -> RUNNING -> DONE
                                          \-> FAILED
```

1. The worker first plays the job through and stores the old and the new sum. Nothing changes. A job with `dryRun` ends here.
2. **Another** person, with `usage.correct.approve`, lets it run.
3. The job takes the charges of a session back and prices the same units again, in the order of their use, as one step. The new charges carry a `ratingVersion` that is one higher.

Later parts of a session that was priced again get the price of the line's own offer. If that was the wrong one, run the job once more: it takes all parts together.

What the job leaves alone: charges that a person took back, and usage that was not charged when it happened. If a new price is higher than the wallet can pay, the rest goes to `unfunded_usage`.

A session that is still running cannot be priced again: 409 `session.open`. Neither can usage whose allowance ended more than 90 days ago, because the customer would then pay for what was covered. A job that waits too long for its approval is refused with 422 `rerating.days`. What to do with a failed job is in [rerating.md](../runbooks/rerating.md).

## Where it is seen

The tab "Usage" of a customer lists every charge with its amount, what the allowance paid, a mark when it is late, and an explanation. "Re-rating" in the menu lists the jobs. The metrics are in [observability.md](../observability.md).
