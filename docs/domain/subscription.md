# Lines, phone numbers and SIM cards

A **line** (in the programs: subscription) is what a customer uses: a mobile number with a SIM card, or a fixed connection. It belongs to one account and has one main offer and up to 20 extras at a time.

## The states of a line

```mermaid
stateDiagram-v2
  [*] --> CREATED
  CREATED --> PENDING_ACTIVE: order accepted
  PENDING_ACTIVE --> ACTIVE: activation confirmed
  PENDING_ACTIVE --> CANCELLED: order cancelled or rolled back
  ACTIVE --> SUSPENDED: first reason set
  SUSPENDED --> ACTIVE: last reason taken away
  ACTIVE --> PENDING_TERMINATE: end planned
  SUSPENDED --> PENDING_TERMINATE: end planned
  PENDING_TERMINATE --> ACTIVE: end taken back, no reason set
  PENDING_TERMINATE --> SUSPENDED: end taken back, a reason is set
  PENDING_TERMINATE --> TERMINATED: end reached
  TERMINATED --> [*]
  CANCELLED --> [*]
```

Every other step is refused with 409 `subscription.transition-not-allowed`. The answer names the state and the steps that are possible now.

Each step writes one row into `subscription_status_history` and makes `version` grow. From the activation on, it also sends one event with the whole line. The event says that a line is `suspended`, never why. A line that never worked has no event and is not in the export, so charging, mediation and billing never hear of a cancelled order.

## Reasons

A suspended line has a set of reasons, not one. It works again when the set is empty.

| Reason | Set and taken away by |
|---|---|
| `CUSTOMER` | the customer, or staff with `subscription.change` |
| `FRAUD` | staff with `subscription.fraud-suspend` |
| `DUNNING` | only the events of billing |

Taking away a reason of somebody else is refused with 403, so a paid bill never lifts a fraud block. A reason can also be added or taken away while an end is planned; it decides where the line goes when the end is taken back.

`restriction` stands beside the state: `OUTGOING_BARRED` stops outgoing calls. An emergency call always works.

## Offers of a line

A line keeps its offers in `subscription_item`, each with `from_at` and `to_at`. An item runs from the first moment until just before the second. The database refuses two main offers at the same moment.

- **Change now** closes the running item and opens the next one at the same instant.
- **Change with the next period** is an order that waits for that day. The line shows what will come; the items change when the day has come. Only one change can wait; a second is refused with 409 `subscription.change-waiting`.
- **An extra** runs until the end of the period of its account.
- **A line that needs another one**, such as an extra line for the family, cannot outlive it. A change or an end that would break this is refused with 422 `offer.dependency` and the lines it concerns.

Each of these changes, and the end of a line, is an order. The answer is 202 with the line, and `openOrders` names what still works on it. See [orders.md](orders.md).

## End of a line

`terminate` without a day ends the line now. With `on`, that day is the last day of service: the line ends at midnight after it, in the time zone of the account. Until that midnight the end can be taken back, afterwards 409 `subscription.end-reached`. A task looks for lines whose end has come every minute; the line ends as of midnight, also when the task comes later.

When the last line of an account that has nothing else has ended, the account goes to its final bill.

## Phone numbers

| State | Means |
|---|---|
| `AVAILABLE` | can be given to a line |
| `RESERVED` | held for 30 minutes for the person who picked it |
| `ASSIGNED` | belongs to a line |
| `QUARANTINE` | rests for 90 days after the end of its line, so a new owner gets no calls for the old one |
| `RETIRED` | never used again |

Two people who ask for free numbers at the same moment get different ones: the database skips rows that somebody else is taking. A unique index makes sure that a number belongs to one living line only. The same holds for the SIM card.

A SIM card is `AVAILABLE`, `RESERVED`, `ASSIGNED` or `RETIRED`. It is not used a second time. The number and the card of a cancelled order are free again, because nobody used them.

## Import

Numbers and SIM cards come as CSV with up to 10,000 lines. A file is taken as a whole or not at all: the answer names the lines that are wrong. Lines that were imported before are counted and left as they are, so the same file can be sent again. A card number that is known with another SUPI is a fault.

## For the other services

`GET /internal/{tenantId}/export/subscriptions` and `/accounts` give all lines and accounts with their `version`, page by page in the order of their ids. A new or damaged copy is filled from there while the events go on; the higher `version` wins. The gateway has no route to `/internal`, and only the logins of the services may read it.
