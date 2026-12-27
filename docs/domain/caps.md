# Spending caps, thresholds and unfunded usage

How spending stops before a bill gets out of hand, who hears of it, and what becomes of usage that nobody pays for. All of it lives in the service `charging`.

## The cap

A cap is a balance of the kind `CAP`. It pays for nothing. It counts what is spent without tax in its rating groups, **beside** the wallet or the credit limit that pays. See the two roles in [ADR-003](../adr/ADR-003.md).

Every account has one cap from the start, `ROAMING`: 50.00 for each period, for roaming data, in the currency of the account. It is made together with the period and all lines of the account share it.

At 0.002000 for each 102,400 bytes:

| Spent | Steps | Bytes | What happens |
|---|---|---|---|
| 39.998 | 19,999 | 2,047,897,600 | nothing |
| 40.00 | 20,000 | 2,048,000,000 | `cap.threshold-crossed`, `WARNING` |
| 49.90 | 24,950 | 2,554,880,000 | the next quota is cut to 5,120,000 bytes and is marked as the last one, with `TERMINATE` |
| 50.00 | 25,000 | 2,560,000,000 | `cap.threshold-crossed`, `REACHED`. No quota any more: `QUOTA_LIMIT_REACHED` |

Quota is reserved in the cap as in every other balance, while the account is locked. So two sessions cannot pass the cap together. `CapTwoSessionsIT` plays that.

**Usage past a cap is not charged.** A late file or a network that reports more than it was granted can bring more than fits. What is past the cap goes to the unfunded usage with the reason `CAP`. A customer who never agreed never pays more than the cap.

Usage counts in the cap of the period in which it happened. When a period has no cap yet, for example because usage of an earlier month arrives or the line has ended, the cap is made in the same call, before anything is booked. Without a cap nothing is granted or charged from money.

## Lifting it

`POST /api/charging/v1/accounts/{id}/caps/{code}/lift` with the version of the text that was shown. In the console it is "Lift the cap" on the tab "Balances". A customer can do it for the own account, staff with the permission `cap.lift`.

- It counts for the running period only. The next one begins with a new cap.
- The limit stays 50.00 and spending goes on counting; only the stop is gone.
- `cap_consent` keeps who agreed, when, on which way and to which text. A cap is lifted once: a second time gives 409 `cap.already-lifted`.
- An old text gives 409 `cap.text-outdated`. The version in force is `chargeline.charging.cap-consent-text`.
- Sessions that were stopped, or got their last quota, hear `REAUTHORIZATION` and ask again.
- What is already in the unfunded usage is not charged afterwards.
- At 100.00 one more event is sent, `EXTRA`.

## Thresholds

| Balance | Event | When |
|---|---|---|
| `CAP` | `cap.threshold-crossed` | at 80% `WARNING`, at 100% `REACHED`, after a lift at 100.00 `EXTRA` |
| `ALLOWANCE` | `balance.threshold-crossed` | at 80% and at 100% |
| `CREDIT` | `balance.exhausted` | when the credit limit is reached. Usage past it is billed |

The customer hears of these events by email or SMS, see [notifications.md](notifications.md).

A mark is crossed when the use was below it before a report and is not below it after. When one report crosses several marks, only the highest is told; the others are remembered as crossed. `bucket_threshold` holds each mark of each balance once, so several instances still send one event.

The last bit of a limit can be too small for one more step of the price that was just used. Then the limit counts as reached, even if a service with a smaller step still fits.

## Unfunded usage

Usage that the network reported and nobody pays for is kept in `unfunded_usage`, and `usage.unfunded` is sent in the same transaction.

| Reason | Means |
|---|---|
| `FUNDS` | the wallet was empty |
| `CAP` | past a spending cap |
| `NO_PRICE` | the plan has no price for it |
| `NO_LINE` | no line has this subscriber |

`/console/charging/unfunded` lists it, newest first, with what it is worth at list price. A day is a day of the operator. It needs `usage.unfunded.read`. What to do when it grows is in [unfunded-usage.md](../runbooks/unfunded-usage.md).

## Changing the policy

The policies stand in `cap_policy`, one row for each operator and code. A new amount counts for periods that are made after it. A cap that exists keeps its limit, its marks and what was used.

## Limits of this design

- A cap that is made later than its period starts at 0. So what was spent before an operator came to the version with caps is not counted.
- When a credit limit is lowered below what was used there is no new quota, and no event, because no use crossed the mark.
- A cap is shown by `/caps` only. The list of balances and its movements leave it out, because nothing in it can be spent.
- When this version is taken back, the caps that exist go on counting and stopping.
