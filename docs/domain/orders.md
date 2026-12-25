# Orders

An **order** is a wish that can be followed: it begins as a draft, is priced, checked and sent, and becomes a plan of tasks. It belongs to one account and has 1 to 50 items.

## The states of an order

```mermaid
stateDiagram-v2
  [*] --> DRAFT
  DRAFT --> ACKNOWLEDGED: sent, every rule kept
  DRAFT --> HELD: sent, over the credit limit
  HELD --> ACKNOWLEDGED: released by a supervisor
  ACKNOWLEDGED --> IN_PROGRESS: the first task starts
  IN_PROGRESS --> COMPLETED: every item is done
  IN_PROGRESS --> PARTIAL: some items are done, the others failed
  IN_PROGRESS --> FAILED: no item is done
  HELD --> PENDING_CANCELLATION: cancelled
  ACKNOWLEDGED --> PENDING_CANCELLATION: cancelled
  IN_PROGRESS --> PENDING_CANCELLATION: cancelled in time
  PENDING_CANCELLATION --> CANCELLED: everything is undone
  COMPLETED --> [*]
  PARTIAL --> [*]
  FAILED --> [*]
  CANCELLED --> [*]
```

A draft that nobody touches for 7 days is deleted, and what it held is free again.

## Items

| Action | Says |
|---|---|
| `ADD` | a new line, or an extra for the line in `subscriptionId` |
| `MODIFY` | another offer, now or with the next period |
| `DELETE` | the end of a line, now or after a day |
| `NO_CHANGE` | the line is named and stays as it is |
| `SET_STATE` | never in a cart, see below |

`PUT /orders/{id}/items` replaces the whole list. It holds the numbers and cards of the new list for 30 minutes and frees those that are no longer in it. A number that somebody else holds is refused with its item.

## From the draft to the plan

1. `preview` works out the price and stores it with the draft: what happens once, the first period by its days, the next full month, and the tax for display. Field 20 from 16 January costs 20.00 × 16 / 31 = 10.32 for the rest of January. A price that a browser sends is ignored. After a new cycle day the first period is a short one, and its own days count.
2. `submit` checks in this order. The first group that fails is the answer.

| Check | Answer |
|---|---|
| the version is the one that was read | 412 |
| it is still a draft, the account is not closed, a price was shown | 409 |
| no other open order works on the same line | 409 `order.line-busy` or `order.line-waiting` with the other order |
| offers can be sold, needed offers are there, numbers and cards are held, age | 422 with **every** fault and its item |
| the price is the one that was shown | 409 `order.price-changed` with both prices |
| open balance and this order stay within the credit limit | the order is taken as `HELD` |

When the hold on a number has ended, the answer offers three free ones.

The credit check counts what the account owes and the first payment of this order. It does not count other open orders.

## The plan

Each item becomes tasks that wait for each other. An item whose offer needs the one of another item, such as an extra line, waits until that one works. The whole plan is written in the transaction of `submit`; offers that need each other in a circle are refused.

| Item | Tasks |
|---|---|
| new mobile line | reserve, create, switch on, confirm, tell the customer |
| new fixed line | create, switch on, confirm, tell the customer |
| other offer | change the speed (only when it differs), change the offer, tell the customer |
| extra | change the offer, tell the customer |
| extra with a one-time price on a prepaid account | take the money, change the offer, tell the customer |
| end | switch off, confirm, release number and card, tell the customer |
| state | change the state, tell the network, tell the customer |

One line has at most one running order and one that waits for a date. The primary key of `open_line_order` makes sure of it, also when two orders are sent at the same instant. An extra may be sold while a change of the offer waits for the next period.

## Orders for a state

Suspending or resuming a line makes an order with one `SET_STATE` item. Its first task, the change on our side, is done in the same transaction, so charging hears of it at once. It never waits for another order: who has paid gets the line back also while a change of the offer is open.

`subscription.net_barred` is what the network has confirmed. While it differs from what the state asks for, the API answers `applying: true` and the page and the list of lines show "being applied".

## Carrying it out

When a task ends, the ones that wait only for it become ready in the same transaction. Tasks on our side run at once. A task for the network puts a job on the queue `network.activation`; its worker talks to the network outside of any transaction.

**A command is sent only while it is wanted.** Before each send the worker locks the line and reads order and task again. A command has an id, `<task>:<number of the try>`, and one id belongs to one content, which is stored before the first send. After a missing answer the worker first asks what became of the command, and sends the same one again only when the network does not know it.

A task that takes money from a wallet works the same way: its job is on the queue `charging.purchase`, its key is the item, and [Balances](balances.md) says what happens when an answer is lost.

**The last word wins.** Every command carries a number that grows per line. The network refuses one that is older than what it has judged (`NET-409-OLDER`), so a slow activation cannot undo a later switch-off. A state order counts that as success, because a newer state has reached the network; everything else takes a new number and is sent again.

| Answer | What follows |
|---|---|
| done | the next task |
| nothing, or a fault of the network | the queue tries again, six times in all |
| refused with a code | a person decides, at once |

## Stuck orders

A task that cannot go on opens one **fallout case** with a code. The code decides which repairs are offered.

| Code | Repairs |
|---|---|
| `NET-409-NUMBER` | another number, roll back |
| `NET-409-SIM` | another SIM card, roll back |
| `NET-422-PROFILE` | try again, roll back |
| `TECH-EXHAUSTED` | try again, mark as done, roll back |
| `LINE-BUSY` | try again |
| `STATE-MISMATCH` | mark as done, roll back |

A task that suspends, opens or ends a line can only be tried again or marked as done, whatever the code. So can one that undoes something. A task that takes money, or gives it back, can never be marked as done, because only charging knows what became of it.

A roll back covers the item of the failed task and every item that waits for it. Field 35 with two extra lines: when the second line is refused, the first and the third work and the order is `PARTIAL`; when the first is refused, all three end and it is `FAILED`.

## Taking an order back

Cancel covers the whole order. Tasks that never started are skipped. Those that were started are undone in reverse, also when nobody knows whether they succeeded: a lost answer may hide a success. The order is `CANCELLED`, and number and card are free, only after the network has confirmed every step back.

There is a point of no return: a line works, a change applies, or the network was asked to end a line. After it the answer is 409 `order.past-point-of-no-return`. Orders for a state are never taken back (`order.state-order`), because that would lift a block.

## Changes on a day

A termination after a day and a change with the next period are orders whose first task has a day. Every minute the due ones start. If another order works on the line at that moment, the change waits for the next minute; after an hour a person sees the case `LINE-BUSY`. The change counts from its day, not from the minute in which it ran.

## An account with an open order

An account goes to its final bill only when its last line has ended and no open order adds another one. An order that adds a line opens an account in final billing again, in the same transaction. Closing the account at that moment either comes first, and the order is refused, or comes too late.
