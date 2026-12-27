# Messages to customers

How a customer hears of a limit, a renewal or a new line: once, in plain words, at a decent hour. All of it lives in the service `commerce`.

## The way of a message

1. An event of `charging.balance.v1` arrives, or the `NOTIFY` step of an order is reached.
2. In one transaction the service picks the text, checks the hour and the limit of the day, and stores a row in `notification`. A row that may go now is queued as well: urgent types in `notification.urgent`, the others in `notification.send`. Each queue has its own workers, so a crowd of ordinary messages does not hold up an urgent one.
3. A worker takes the job, reads the address and decrypts it, calls the provider, and stores the result. No transaction is open during the call.
4. A job runs each minute and queues what has become due.

| Type | Because of | Urgent |
|---|---|---|
| `allowance-80`, `allowance-100` | `balance.threshold-crossed` | no |
| `cap-80`, `cap-100`, `cap-extra` | `cap.threshold-crossed` | yes |
| `balance-exhausted` | `balance.exhausted` | yes |
| `renewal-failed` | `period.renewal-failed` | no |
| `line-active` | the `NOTIFY` step of an order with a new line | no |

## Once

The key `<event id>:<type>` is unique for each operator, so an event that arrives again changes nothing. The provider gets the id of the row as its own key. When the service stops after the call and before the result is stored, the message is offered again with the same id, and the provider knows it.

## When

- From 08:00 to 20:00 in the time zone of the account, otherwise at the next 08:00. This is also right on the days when the clock changes.
- Urgent types ignore the hour. Which types are urgent is decided by us and not by an operator.
- At most 10 messages for each account and local day. Urgent ones and those that failed do not count. A retry that moves to the next morning counts for that day. The rest is `SUPPRESSED` and can be seen.
- An event that is older than 24 hours gives no message, and a message that has been due for 24 hours is not sent any more: `TOO_OLD`.

## Where to

Urgent types go to the phone number, or to the email address when there is no number. Other types go to the email address first. A type without a text for the possible channel, or a customer without an address, gives `FAILED` with `NO_ADDRESS`.

## States

| State | Meaning |
|---|---|
| `PLANNED` | waits for the morning or for the next try |
| `QUEUED` | on its way |
| `SENT` | the provider took it |
| `FAILED` | given up, with a reason |
| `SUPPRESSED` | not sent on purpose, with a reason |

When the provider does not answer, or answers that it cannot work or does not know our login, there are six tries within about 25 minutes. Only when it refuses the message itself (status 400, 413 or 422) there is no second try.

`/console/accounts/{id}/notifications` lists the messages of an account. It needs `customer.read`.

## Texts

An operator changes its texts under `/console/settings/templates`, with the permission `template.manage`. Each change makes a new version, and a message that waits already keeps the version it was planned with.

A text has placeholders like `{{operator}}` and nothing else: no conditions, no expressions. `{{7*7}}` stays as it is written. An unknown placeholder is refused with its name when the text is saved. A value that is missing at the time of sending gives `FAILED` with `VALUE_MISSING`, never a gap in the text. Line breaks and hidden characters in a value become a space.

Messages are plain text. The text of an SMS has up to 480 characters before the values are filled in, an email up to 10,000 and a subject.

## The address

It is decrypted just before the call and is in no log, no trace, no queue and no row outside `contact_point`. `NoAddressLeakIT` looks for it in the logs, the spans, the outbox, the inbox and the messages.

## Demo

The provider of the demo is the sandbox. Its inbox is at `http://127.0.0.1:21007/messages`. Nothing leaves the computer.

## Switching it off

With `NOTIFICATIONS_ENABLED=false` nothing is planned or sent. The events wait in Kafka for 7 days, and those younger than 24 hours are told when it is on again. The step of an order is done without a message.

What to do when messages fail is in [messages-failing.md](../runbooks/messages-failing.md).
