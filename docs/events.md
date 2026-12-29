# Events and jobs

How a service tells others what happened, how it hands work to itself, and what happens when a broker or a reader fails. The code is in `platform/platform-messaging`; no other module may use a Kafka or RabbitMQ class, and the build fails when one does.

| | Event | Job |
|---|---|---|
| Says | something happened | do this |
| Broker | Kafka | RabbitMQ |
| Readers | any number, each at its own pace | one worker of the same service |
| Kept | as long as the topic says | until it is done |

## The way of a message

```mermaid
sequenceDiagram
  participant A as Action in a service
  participant D as Its database
  participant R as Relay
  participant B as Broker
  participant C as Reader
  A->>D: change and outbox_event, one transaction
  R->>D: up to 500 waiting rows, oldest id first
  R->>B: the whole batch
  B-->>R: acknowledgements
  R->>D: published_at, one update
  B->>C: a poll of up to 500 events
  C->>D: inbox_message and the effect, one transaction
  C-->>B: done
```

- `Outbox.publish` and `Outbox.enqueue` refuse to work outside a transaction. When the transaction is taken back, the message was never there.
- A message can arrive **more than once**: the relay may stop after sending and before marking. The reader writes the message id into `inbox_message` in the transaction of its effect, so the second arrival has no effect.
- Each destination has its own relay, thread and database connection. Of several instances of a service one relays for each destination, chosen by a lock in the database. When RabbitMQ is away, Kafka rows go on.
- Rows of one key are written while their aggregate row is locked, so their ids have the right order. After a failed send a later event can still arrive first. Therefore a projection stores the `version` it has seen and ignores an older one.
- The content of a message may have 256 KiB.

## The envelope

`contracts/events/envelope.schema.json` describes what stands around every message: `id`, `type`, `schemaVersion`, `tenantId`, `occurredAt`, `key` and `data`. The content of `data` has its own file, `<type>.v<version>.schema.json`.

Inside one version only optional fields may be added. `scripts/check-event-schemas.py` compares with `origin/dev` and refuses everything else: a removed field, another type, a new duty, a new limit. For such a change make a new version beside the old one.

A field with `"x-sensitive": true` is shown as `***` in the list of dead letters.

## Which events there are

| Topic | Event | Key | Says | Kept |
|---|---|---|---|---|
| `commerce.catalog.v1` | `offering.published` | version | a version of an offer is published, with all its prices and allowances | the newest event of each version, for ever |
| `commerce.catalog.v1` | `offering.retired` | version | its sale was stopped; the whole version again, because it replaces the event before | the same |
| `commerce.account.v1` | `account.created`, `account.changed` | account | the whole account with number, terms, state and the name of its customer. Never a contact, a birth date or a document number | 30 days |
| `commerce.account.v1` | `subscription.activated`, `.changed`, `.suspended`, `.resumed`, `.terminated` | account | the whole line with number, SUPI, state, restriction and offers, and the day from which the change counts | 30 days |
| `commerce.order.v1` | `order.state-changed` | order | an order was sent, held, released or moved on, with its items and without prices. A draft has no event | 14 days |
| `commerce.order.v1` | `order.fallout-opened`, `order.fallout-closed` | order | a step of an order needs a person, and the end of that case with its repair | 14 days |
| `charging.charge.v1` | `charge.recorded`, `charge.reversed` | account | money was used or given back, with net, tax, gross, units and the price behind it | 45 days |
| `charging.charge.v1` | `cutoff.reached` | operator, one in each partition | every charge of a period that belongs on its invoice stands before this event. It carries the number and the sum of those charges | 45 days |
| `charging.charge.v1` | `wallet.changed` | account | money came into a wallet, or left it, without a charge | 45 days |
| `charging.balance.v1` | `period.renewed`, `period.renewal-failed` | account | a new period of a line began, or its wallet had too little for it | 7 days |
| `charging.balance.v1` | `session.expired` | account | the network fell silent and the session was ended, with the quota that came back | 7 days |
| `charging.balance.v1` | `cap.threshold-crossed` | account | spending came near a cap, reached it, or went on far past it after a lift | 7 days |
| `charging.balance.v1` | `balance.threshold-crossed` | account | 80% or all of an allowance is used | 7 days |
| `charging.balance.v1` | `balance.exhausted` | account | the credit limit is reached | 7 days |
| `charging.balance.v1` | `usage.unfunded` | account, or the entry when no line is known | usage that nobody pays for, with the reason and its list value | 7 days |
| `mediation.usage.v1` | `usage.normalized` | account | a record of usage that belongs to a line and may be priced, with the account of the time of use | 14 days |
| `platform.control-total.v1` | `control.total` | operator | what a service counts in its own tables for one source and day. The latest message counts | 30 days |
| `billing.receivable.v1` | `payment.captured` | account | a payment arrived, with its purpose. Only `TOPUP` moves a wallet. Billing sends it as soon as it takes payments; charging reads it already | 45 days |

Accounts and lines share one topic and one key, so a reader never sees a line before its account. The topic is not kept for ever, because a kept topic holds one event for each key and the lines of an account would push each other out. A new reader, or one that lost its copy, first takes everything from `GET /internal/{tenantId}/export/{accounts|subscriptions}` of commerce and then follows the topic. The higher `version` wins. How charging uses them is in [domain/balances.md](domain/balances.md). Which of the events of `charging.balance.v1` a customer hears of is in [domain/notifications.md](domain/notifications.md). What a line is and how it changes is in [domain/subscription.md](domain/subscription.md). How a record of usage becomes an event is in [domain/mediation.md](domain/mediation.md), and how it is priced, with the cut-off of a period, in [domain/late-usage.md](domain/late-usage.md).

Prices are net, as text. Quantities are in the smallest unit: bytes, seconds, messages. A reader never has to call commerce to understand an event.

## Reading events

A reader is a bean of the type `EventConsumer`.

- It gets the new events of a poll as **one list** for one operator, and does its work with statements for the whole list. Tests count that 1 and 500 messages need the same number of round trips.
- When it throws, the poll is done again one event at a time, so one bad event does not hold up the others.
- A bad event is tried again after 0.5 s, 2 s and 8 s. After that it goes to `<topic>.<consumer>.dlt`, and the reader goes on.
- When the database is away, nothing is counted as a try. The reader waits.
- A reader with `strict() = true` never leaves an event out. It stops the partition and tries again each minute. See [the runbook](runbooks/strict-consumer-stopped.md).

## Working on jobs

A worker is a bean of the type `JobWorker`, its queue is a `JobQueue` with the first and longest pause and the number of tries. The queue is a quorum queue: RabbitMQ keeps the pause between tries, and after the last one it moves the job to `<queue>.dlq`. That move is confirmed as well, so a dead letter is not lost while that queue is away.

A worker that calls something outside commits before the call and after it, never during it. A worker with an effect in the database uses `Inbox.once`.

A refusal by the other side is a result and not a failure: the worker stores it and the job is done.

## Dead letters

A platform administrator finds them under `/console/ops/dead-letters`, for each service and broker, newest first. "Replay" handles the message again after a reason was given. An event is handled at once and disappears only when that worked; a job goes back into its queue.

The page shows up to 100. It looks through the whole dead letter topic of an event, so an old letter is not forgotten behind many that were settled. Of a queue it sees the first 1,000 waiting jobs, or fewer when they are large (about 16 MiB); the next ones appear when those are gone.

## Numbers

| Metric | Says |
|---|---|
| `cl_outbox_pending` | rows that wait, per `destination` |
| `cl_outbox_oldest_seconds` | age of the oldest waiting row |
| `cl_consumer_lag` | events a `consumer` has not read yet |
| `cl_dead_letters` | dead letters per `source` and `consumer`; with `strict="true"` the stopped partitions |

They are measured every 15 seconds. When a broker cannot be asked, its numbers disappear instead of staying at an old value.

Sent rows are deleted after 3 days. Inbox rows are deleted after 60 days, which is longer than any topic keeps its events.

## Trying it out

In the demo stack each service has an endpoint that sends a message without meaning. `failures` says how often its reader refuses it, so a dead letter can be made on purpose:

```
POST /api/commerce/v1/ops/probes
{"destination": "kafka", "label": "hello", "failures": 0}
```

It needs the login `ops.admin` and exists only with the profile `demo`.
