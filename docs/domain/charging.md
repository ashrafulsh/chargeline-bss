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

The lock of the account is held for two round trips. A call that waits longer than 250 ms for it gets 429 and nothing has changed.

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

## Special cases

| Case | Answer | What is kept |
|---|---|---|
| The session is unknown, the id is a UUID | works as usual | a session is opened under that id |
| The session belongs to another client | 404 | nothing |
| The subscriber is unknown | 404 | the use, in `unfunded_usage` with `NO_LINE` and a token in place of the subscriber |
| The session has ended | 200, `END_USER_SERVICE_DENIED` for each group | the use is booked |
| The line is suspended or restricted | 403 | the use is booked |
| Nothing is left at the opening | 403 `QUOTA_LIMIT_REACHED` | no session |
| More was used than there is money for | 200 | the rest, in `unfunded_usage` with `FUNDS` or `CAP` |
| The group has no price | 200, `RATING_FAILED` | the use, in `unfunded_usage` with `NO_PRICE` |
| No charging id, and the traffic of this client also comes in files | 400 | nothing, the file brings the use |
| A sequence number that jumps ahead | works as usual | `SEQUENCE_GAP` on the session |

What is odd about a session stands in `charging_session.anomalies` and is counted in `cl_nchf_anomaly_total`.

## A network function

```
scripts/tenant.sh network <slug> <client> <notify address>
```

makes a certificate, a login client and the row in `nf_registration`. The operator of a call always comes from that row, never from the message. A call needs all three: the token with the scope `nchf-convergedcharging`, and the certificate whose subject stands in the row of the same client.

`load/netsim/session.sh tobias s2` plays a session against the running stack.
