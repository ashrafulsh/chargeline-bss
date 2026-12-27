# Balances and periods

What an account has, who may change it, and what happens when a new period begins. All of it lives in the service `charging`.

## Balances

A balance is a row in `bucket`. What the two roles are is in [ADR-003](../adr/ADR-003.md).

| Kind | Role | Unit | Belongs to | Lives |
|---|---|---|---|---|
| `ALLOWANCE` | funding | bytes, seconds or messages | a line, or the whole account when it is shared | one period |
| `WALLET` | funding | money with tax | a prepaid account | for ever |
| `CREDIT` | limit | money without tax | a postpaid account | one period |
| `CAP` | limit | money without tax | an account, see [caps.md](caps.md) | one period |

What is free is `granted - used - reserved`.

## Changing a balance

1. Lock the row of the account, before anything else. There is no lock of a bucket. Work on several accounts takes them in the order of their ids; if two still wait for each other, the database stops one and it is tried again.
2. Write a `balance_entry` with what changes and why.
3. Add it to the bucket, in the same statement.

The database function `move_buckets` does steps 2 and 3. Two places call it: `BalanceBook`, and `session_write` for the [charging sessions](charging.md). The build fails when another class touches the table of buckets. The same reason counts once: an entry is unique by its bucket, kind and reference, so a payment that is told three times is credited once, and one payment can never reach two wallets.

Entries and charges are never changed or deleted. The login of the service has no right to do so.

`verify_buckets()` compares every bucket with the sum of its entries. Charging runs it once an hour for each operator and shows the result as `cl_bucket_faults`; see [the runbook](../runbooks/bucket-mismatch.md).

## Periods

A period lasts from midnight of one cycle day to midnight of the next, in the time zone of the operator. In a shorter month the cycle day is its last day.

| | Postpaid | Prepaid |
|---|---|---|
| The next period is made | 24 hours ahead, so nothing is left to do at midnight | when it begins, because the wallet pays for it |
| It costs | nothing here, the bill asks for it | the monthly price with tax, at once |

`charging_account.renew_at` says when an account has work next. A job looks once a minute for accounts whose time has come and gives each its own transaction, so one that fails does not hold up the others. `allowance_period` has one row for each line, offer and period: however many jobs run, a period is opened once.

### Starting in the middle

A line that starts or changes its plan inside a period gets its part of the allowance: `amount x days left / days of the period`, rounded up to whole MiB, minutes or messages. An extra with a one-time price gives its whole amount.

| Offer | From 16 to 31 January | |
|---|---|---|
| 5,120 MiB | 5,120 x 16 / 31 = 2,642.58 | 2,643 MiB |
| 1,000 minutes | 1,000 x 16 / 31 = 516.13 | 517 minutes |

When a plan changes now, the old allowance ends at that moment. **What is left of it is lost**, and a prepaid account gets no money back for the days it paid. When the change waits for the next period, nothing is lost.

### Another cycle day

The running period ends when it would have ended. The one after it is short, from that day to the first new cycle day, and is a period of its own with the whole allowance and the whole price.

### When the wallet has too little

- There is no allowance, and `period.renewal-failed` is sent once for that period, with the price and what was there.
- The line goes on and pays usage from the wallet.
- Only money that comes in tries again; no other change takes money for it. It then costs, and gives, only the days that are left. The period still ends on the same day.

Example, 10.00 a month and 20% tax: with 5.00 in the wallet nothing happens. A top-up of 10.00 on the first day pays 12.00 and leaves 3.00.

When several offers of an account are due and the money is not enough for all, the plans of all lines come before the extras, and the older before the newer.

### When the news comes late

An end that was announced counts from its day, so the wallet does not pay for a period after it. A plan change that waits for the next period is known here only when it is done, some seconds or longer after midnight. Has the wallet paid for the old plan by then, the renewal is reversed, its period is marked `VOID`, and the new plan is paid from the whole wallet.

## Buying from the wallet

An extra with a one-time price on a prepaid account is paid before the network hears of it. The order gets the step `COLLECT_PREPAID`, which asks charging with the id of the order item as its key. The price comes from the offer that charging knows, never from the caller.

| Charging answers | The order |
|---|---|
| paid | goes on |
| `wallet.insufficient` | ends as failed, nothing was changed, the wallet keeps its money |
| `purchase.cancelled`, `purchase.not-possible` | ends as failed |
| nothing, or an error | asks again after 1, 5, 30, 120 and 600 seconds, then a person decides in "Stuck orders" |

The key makes every repeat safe: an item is paid once, however often it is asked for.

**An answer can be lost after the money was taken.** So whenever an order is taken back and this step was ever started, commerce asks charging to undo the purchase, also when it never heard that it was paid. Charging then gives the money back once. If it has never heard of the item it remembers it as cancelled, and a purchase that was still on its way is refused. An item that was taken back is never tried again; the customer orders anew.

Example: Extra 5 GiB costs 5.99 with tax. A wallet of 10.00 keeps 4.01. A wallet of 5.00 is refused and keeps 5.00.

On a postpaid account the bill asks for the one-time price.

## Changing a balance by hand

One person asks, with an amount, a reason and a note; another one approves or rejects. Nothing moves before that.

- There is no amount that needs no approval.
- Nobody decides about an own request. The service refuses it with `four-eyes` and the database does too.
- A change can take away at most what is free. This is checked when it is asked for and again when it is approved, because the customer may have used it in between.
- A change of the wallet is told as `wallet.changed`. The limits of a postpaid account are not changed here, but on the account.
- The audit trail has both people.

## What the screen shows

The tab "Balances" reads a copy in Redis that is at most five seconds old. It is for the eye only: every change looks at the database.

## Charges

A `charge` is money that was used, with its price, tax and reason. A renewal and a one-time purchase of a prepaid account are such charges; usage will be one. A mistake is not corrected in place: a second charge of the kind `REVERSAL` has the same amounts with the other sign, names the first one and gives the money back, once.

The topic `charging.charge.v1` tells everything that moves a wallet: `charge.recorded`, `charge.reversed`, and `wallet.changed` for money that comes in. Added up, they are the wallet.

## Where the facts come from

| Copy | From | |
|---|---|---|
| `charging_account`, `charged_subscription` | `commerce.account.v1` | an older `version` than the stored one is ignored |
| `price_plan_snapshot` | `commerce.catalog.v1` | the price with tax of each step is worked out once, when it arrives |
| money that was paid | `billing.receivable.v1` | |

The first two readers never leave an event out. A line with an offer that is not known here stops its partition until the offer has arrived; see [the runbook](../runbooks/strict-consumer-stopped.md).
