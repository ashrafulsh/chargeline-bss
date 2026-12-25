# Rating

The module `rating-kernel` answers two questions: what does this usage cost and which balance pays for it (`RatingKernel.rate`), and how much may a session use before it asks again (`QuotaPolicy.decide`). It reads no clock, no file and no database, and its jar has no dependency. The caller loads the balances, calls the kernel, and stores the result.

## From units to money

A price has a **step**, a **minimum** (0 or whole steps) and an amount for each step.

| Units of the session `u` | Billed units |
|---|---|
| 0 | 0 |
| up to the minimum `m` | `m` |
| more | `m + ceil((u - m) / step) x step` |

The amount is billed units divided by the step, times the price. These are whole numbers of steps, so nothing is rounded here. A report costs the difference between the amount after it and the amount before it; see [ADR-004](../adr/ADR-004.md). Prices are net; see [ADR-014](../adr/ADR-014.md).

## Who pays

1. **Allowances**, exactly and without rounding: the one that ends first, then the lowest priority, then the lowest id. Units from an allowance do not move the counter of the price.
2. **Money** for the rest: the wallet of a prepaid account at the gross price, or the bill of a postpaid account at the net price. The bill has no end.

**Limits** pay for nothing. A spend cap and a credit limit count the net money beside the payment.

| While rating usage that already happened | The units past it |
|---|---|
| the wallet is empty | are not charged: `Unfunded`, reason `FUNDS` |
| a cap is reached | are not charged: `Unfunded`, reason `CAP`. A tie with the wallet counts as `CAP` |
| the customer lifted the cap | are charged, and the cap goes on counting |
| the credit limit is passed | are charged. This limit only stops new grants |

Units that are not charged do not move the counter. Paid units end on a whole step or with the usage.

A group without a price gives `NoPrice`, never an amount of zero. This also holds when an allowance would cover the usage: it is a fault in the catalog and has to be seen.

## How much a session is given

The session gets what it asks for, at most the usual size of its group, and at most what allowance, money and **every** limit still permit.

| Group | Usual size |
|---|---|
| Home data | 104,857,600 bytes when at least 1 GiB can be used, else 10,485,760 |
| Roaming data | 5,242,880 bytes |
| Voice | 300 s |
| SMS | 1 |
| Fixed data | 1,073,741,824 bytes |

- An allowance shared by several lines is divided by the number of other open sessions, but a part is not smaller than 1 MiB while that much is there. After such a part the grant takes no money, because the rest of the allowance is still to be used.
- The session asks again when a fifth of the grant is left.
- The grant names what it holds on each balance. `endedBy` is set when nothing is left behind it: the last grant.
- With no money left, a session may still use the rest of a step that it has paid. A new session gets nothing.

## The result

`Rated` holds the price, every step in its order (which balance, units, amount, counter before and after), what each limit counted, and the new counter. It is stored with the charge, so the question "why does this cost that much" needs no second calculation.

## Vectors

`GoldenRatingTest` reads them from `rating-kernel/src/test/resources/rating-vectors.csv` and writes what the kernel answered to `rating-kernel/target/vectors.txt`.

Data at 0.001000 for 102,400 bytes, voice at 0.045000 for 30 s with a minimum of 60 s:

| Vector | Usage | Result |
|---|---|---|
| D-1 | 1 byte | 1 step, 0.001000 |
| D-2 | 102,400 bytes | 1 step, 0.001000 |
| D-3 | 102,401 bytes | 2 steps, 0.002000 |
| D-4 | 5,242,880 bytes | 52 steps, 0.052000 |
| D-5 | 52,428,801 bytes | 513 steps, 0.513000 |
| D-6 | 102,401 and then 102,399 bytes in one session | 0.002000, then 0.000000 |
| V-1 | 0 s | 0.000000 |
| V-2 | 1 s, and 60 s | 60 s billed, 0.090000 |
| V-3 | 61 s | 90 s billed, 0.135000 |
| V-4 | 91 s | 120 s billed, 0.180000 |
| V-5 | 125 s | 150 s billed, 0.225000 |
| S-1 | 125 s with 100 s of allowance left | 60 s billed, 0.090000 |

Grants. Roaming costs 0.002000 for 102,400 bytes, tax is 20%:

| Vector | Situation | Result |
|---|---|---|
| G-1 | home data, wallet 0.050000 | 41 steps at 0.001200, 4,198,400 bytes |
| Q-1 | shared allowance with 5,242,880 bytes, one other session | 5,242,880 bytes |
| Q-2 | the same with four other sessions | 1,310,720 bytes |
| C-1 | roaming, cap 50.00 with 49.90 used, credit limit 200.00 with 60.00 used | 5,120,000 bytes, 0.100000 held on both, last grant |
| C-2 | roaming, wallet 0.050000, cap far away | 2,048,000 bytes, 0.048000 held on the wallet, 0.040000 on the cap |

Usage that already happened:

| Vector | Situation | Result |
|---|---|---|
| C-3 | roaming, 1,048,576 bytes, the cap of 50.00 is full | nothing charged, all units `CAP`, list value 0.022000 |
| C-4 | the same after the cap was lifted | 0.022000, cap at 50.022000 |
| C-5 | home data, 1,048,576 bytes, credit limit 200.00 with 199.999000 used | 0.011000, limit at 200.010000, a new session gets nothing |
| C-5c | C-5, the same session asks again | the 77,824 bytes left in the paid step, last grant |
| C-5d | C-5c after those bytes | nothing |
| C-6 | roaming, 204,800 bytes, 0.003000 left on the cap | 102,400 bytes for 0.002000, 102,400 bytes `CAP` |
