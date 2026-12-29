# Charging sessions

The network asks for quota, reports what was used and ends the session. It talks to `charging` on port 21003 with the three calls of `contracts/openapi/nchf/chargeline-nchf-subset.yaml`.

## One call

```mermaid
sequenceDiagram
  participant N as Network function
  participant C as charging
  participant P as PostgreSQL
  N->>C: update 7: used 9 MiB, asks for more
  C->>P: session_scene(...)
  Note over P: finds session and line, locks the account, reads everything the decision needs
  P-->>C: account, balances, reservations, earlier answer
  Note over C: SessionTurn decides, without any further question
  C->>P: session_write(...)
  Note over P: charges, entries, reservations, events and the answer, in the same transaction
  C-->>N: 200 with the next quota, after the commit
```

The lock of the account is held for two round trips. A call that crosses a mark of a balance, or finds no [cap](caps.md) yet, takes some more; that happens a few times in a period. A call that waits longer than 250 ms for it gets 429 and nothing has changed. One instance works on at most 8 calls of an account at once, others wait 100 ms and then get 429, so a busy account does not take the connections of the others. When the database cannot be reached the network gets 503 after half a second and sends the use again later.

| Killed | The network sees | After it sends the call again |
|---|---|---|
| before the commit | no answer | the call is worked on for the first time |
| after the commit | no answer | the stored answer, nothing is booked again |

## What a call does

1. **Give back.** All reserved units of a reported rating group come back first, because a report returns the unused part without saying so.
2. **Book.** Use is priced by the [rating kernel](rating.md). It is booked even when the session has ended or the line is suspended: it has already happened.
3. **Grant.** Each requested group gets a quota from allowances first, then money. One `reservation` row for each balance it touches, limits included.
4. **Remember.** The answer is stored with a hash of what can cost something: used and requested units. A call with the same number and the same hash gets the stored answer. With another hash it gets 400.

A release frees every reservation of the session, also of groups it does not name.

## The same call twice

An update or a release carries the id of the session and a number, which is enough to know it again. A create and a one time event have neither, and network functions start their numbers again.

| Call | It is the same as an earlier one when | Else |
|---|---|---|
| Create | client, charging id, line and content are equal, that session is open and was not used yet, and it was sent at the same moment, or one of the two is marked as a retry within 10 minutes | a new session. When the line used the id within 7 days: `CHARGING_ID_REUSED` |
| One time event | client, charging id, line and content are equal, and it was sent at the same moment, or one of the two is marked as a retry within 60 seconds with the same number and time of use | a new charge. When it was marked: `RETRY_NOT_PROVEN` |

A one time event, such as a message, is paid at once and leaves no session open. The answer has `QUOTA_LIMIT_REACHED` when nobody pays for it.

## Live and in a file

Many networks report a session twice: live, and later in a file. Both ways write to one `usage_match` row for each session and rating group, and one rule prevents double and missing charges:

> add the units to the total of the own way, then charge `max(online_units, record_units) - booked_units`

| Order (MiB) | online | record | charged now | booked |
|---|---|---|---|---|
| file part 1: 10, charging was down | 0 | 10 | 10 | 10 |
| live report of part 2: 10 | 10 | 10 | 0 | 10 |
| file part 2: 10 | 10 | 20 | 10 | 20 |

`MatchRows` chooses the row. A live session keeps the row it took first. A session whose create was seen takes the row that begins nearest to its opening. Any other session, and every record, takes the row whose time fits best. A row that has ended takes nothing that began after its end, because charging ids come back. A record of an event and a live event are the same when at most 60 seconds lie between them.

Without a charging id nothing can be matched. So a client whose traffic also comes in files must send one, and a client without files (`files_too = false`) never shares a row with a file.

How the records of files are read and priced, and what happens to those that come late, is in [late-usage.md](late-usage.md).

Its limit: an id that comes back within hours, together with lost messages, can put a part on the wrong row. `MatchPropertyTest` plays 10,000 random sessions: none is wrong when an id stays away for two days, at most one in a thousand when it comes back at once.

## Special cases

| Case | Answer | What is kept |
|---|---|---|
| The session is unknown, the id is a UUID | works as usual | a session is opened under that id |
| The session belongs to another client | 404 | nothing |
| The subscriber is unknown | 404 | the use, in `unfunded_usage` with `NO_LINE` and a token in place of the subscriber |
| The session has ended | 200, `END_USER_SERVICE_DENIED` for each group | the use is booked |
| The line is suspended or restricted | 403 | the use is booked |
| Nothing is left at the opening | 403 `QUOTA_LIMIT_REACHED` | no session |
| More was used than there is money for | 200 | the rest, in [`unfunded_usage`](caps.md) with `FUNDS` or `CAP` |
| The group has no price | 200, `RATING_FAILED` | the use, in `unfunded_usage` with `NO_PRICE` |
| No charging id, and the traffic of this client also comes in files | 400 | nothing, the file brings the use |
| A sequence number that jumps ahead | works as usual | `SEQUENCE_GAP` on the session |

What is odd about a session stands in `charging_session.anomalies` and is counted in `cl_nchf_anomaly_total`.

## A session that falls silent

Every report gives a session new time: the 3,600 seconds of its grant and 300 seconds of margin. Every 10 seconds the sweeper looks for sessions past that time. For each one it locks the account, **reads the session again**, and only when it is still open and still past its time it frees the reservations, sets `EXPIRED` and sends `session.expired`. Without the second look a report that arrives in between would lose its quota; `ExpiryRaceIT` plays that 500 times.

So one silent session holds at most one grant for each rating group for at most 3,910 seconds. The dashboard shows the longest silence as `cl_reserved_units_oldest_seconds`. What to do when it grows is in [reservation-leak.md](../runbooks/reservation-leak.md).

## Telling the network

| What happens | The network hears | What becomes of the session |
|---|---|---|
| the offers of the line change | `REAUTHORIZATION` | goes on, and asks for quota under the new terms |
| money or more data comes in after the last quota was given | `REAUTHORIZATION` | goes on |
| a [spending cap](caps.md) is lifted | `REAUTHORIZATION` | goes on |
| the line is ended, suspended or barred, the account is closed | `ABORT_CHARGING` | `ABORTED` as soon as the network took the notice |

The notice is written in the transaction of the change, one for each open session that named a `notifyUri`. A session without an address is ended at once. 200 and 204 mean taken. 404 means the network no longer knows the session: it is ended and its quota is back. Anything else is tried again, five times in all, and then the session runs until it expires. One network function gets at most two calls at once. A notice waits half a second for its turn at a quick one; at a slow one it goes back to the queue, so the others are not held up.

**Which addresses are called.** The `notifyUri` comes from outside, so it could point at our own machines. It must lie below the registered address of the client, compared part by part and not as text. Its name is resolved once, every address found is checked, and the connection goes to exactly that address. Loopback, private and link local addresses are refused unless `NOTIFY_ALLOWED` names the host and port; link local ones always. Redirects are not followed. `NotifySsrfIT` tries the known tricks. What to do when notices fail is in [notify-failing.md](../runbooks/notify-failing.md).

## A network function

```
scripts/tenant.sh network <slug> <client> <notify address>
```

makes a certificate, a login client and the row in `nf_registration`. The operator of a call always comes from that row, never from the message. A call needs all three: the token with the scope `nchf-convergedcharging`, and the certificate whose subject stands in the row of the same client.

`load/netsim/session.sh tobias s2` plays a session against the running stack, `load/netsim/session.sh ilse roaming` one that roams until just below the cap. The sandbox takes its notices: `curl http://127.0.0.1:21007/smf/notifications` lists them. With `NETSIM_NOTIFY='http://sandbox:21007/smf/notify?client=netsim-slow'` it answers after 6 seconds, with `netsim-gone` it does not know the session.

In the demo the time of a service can be moved, for example to see a session expire: `load/netsim/clock.sh PT3911S`, and `PT0S` to go back.

## Before the first call

A new instance plays some hundred sessions with an invented line before it reports ready, in transactions that are always rolled back. Without this the first calls of the day are ten times slower, because neither Java nor the prepared plans of PostgreSQL are warm. `CHARGING_WARM_UP` sets the longest time for it, `0s` turns it off.

## Why it is slow or refuses

Targets and alerts stand in [observability.md](../observability.md), what to do in the runbook [charging-latency.md](../runbooks/charging-latency.md).

## Measured

The target is a p99 under 100 ms at 350 calls a second. **On the laptop of this project it is missed.** Runs of 5 minutes on 2026-12-27 with `load/sessions.js`, 100,000 lines, HTTP/2 with client certificates, after three minutes of warm-up, k6 and the whole stack on the same machine:

| Calls a second | p50 | p95 | p99 | Refused with 429 | Not sent, since too many waited |
|---|---|---|---|---|---|
| 200 | 16 ms | 40 ms | 115 ms | 0 of 60,001 | 0 |
| 350 | 394 ms | 557 ms | 597 ms | 2.7 % of 98,552 | 6,449 |

At 200 a second it is just over the target, at 350 a queue forms: about 330 calls a second got through. The laptop holds its processor at 12 W, near 1.4 GHz under a long load, and a call needs about 11 ms of processor time in PostgreSQL and 6.5 ms in Java there. In both runs no other call failed and `verify_buckets()` found nothing.
