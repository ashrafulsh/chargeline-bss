# Audit trail

Every change in Chargeline leaves an entry that says who changed what, when and from what to what. The entry is written in the same database transaction as the change. If it cannot be written, the change does not happen.

## What an entry holds

| Field | Meaning |
|---|---|
| `actor_id`, `actor_kind` | the username of a person (`USER`), the client of another system (`SERVICE`), a network function (`NETWORK`). Work that nobody asked for carries the name of the service |
| `role` | the role that allowed the call |
| `action`, `subject_type`, `subject_id` | for example `user.change`, `user`, `nadia.agent` |
| `reason` | the words of the person, where the page asks for them |
| `source_ip` | the address of the browser as the gateway saw it. What the browser claims in `X-Forwarded-For` is thrown away. A service believes this header from private addresses, so only the gateway may be able to reach its port |
| `before`, `after` | only the fields that changed |
| `trace_id` | the trace of the request, see [observability.md](../observability.md). The caller chooses this id, so it helps to look around and proves nothing |
| `at` | the clock of the database, never the clock of a caller |

A sensitive value is kept as `*** 1f0c…`. The letters after the stars are an HMAC with the secret `audit_key`, so two entries show whether a value is the same without showing the value. They can be compared within one operator and one field only. A sensitive value inside a list or an object is kept as `***` alone, so keep it at the top.

Values larger than 32 KiB are cut: `cut` holds their beginning, `bytes` their size and `sha256` the hash of the whole.

## The chain

Each service keeps one chain for each operator. The hash of an entry covers the hash before it and every field:

```
hash = SHA-256(prev_hash || canonical JSON of the entry)
```

The first `prev_hash` is 32 zero bytes. Canonical JSON is UTF-8 with sorted keys and no spaces, a missing value is `null`, numbers have no exponent and no trailing zeros, and times look like `2026-12-24T08:15:30.123456Z`. The numbers of a chain run from 1 without a gap, because the row in `audit_chain` is locked until the change is committed.

The role of the service may add entries. It may not change or delete one.

## The archive

Each entry goes through the outbox to `insight`, which keeps a second copy and walks the chain as the entries arrive. A missing number, a number that comes twice or a hash that does not fit is a finding: it stays in `audit_finding`, counts in the metric `cl_audit_findings_total` and is written to the log. The entry is kept all the same. An entry that arrives twice is kept once. While `insight` or Kafka is away the entries wait in the outbox, and the changes themselves go on.

Once an hour `insight` appends the last hash of every chain to `<day>.txt` in its folder for anchors, `.local/audit-anchors` on this machine:

```
2026-12-24T08:00:00Z <operator> <service> <number> <hash>
```

In production this folder must be storage that can be written once. Whoever owns the databases could otherwise work out a whole chain again, in the service and in the archive, and only the anchors would show it.

## Looking into it

`/console/audit` is for the roles with `audit.read`. It finds by the whole username, the whole name of the thing that was changed, the action, and days in the zone of the operator. The list shows no values; opening an entry shows them. The export holds the newest 10,000 entries that fit the filters. A cell that begins with `=`, `+`, `-`, `@`, a tab or a line break gets an apostrophe, so a spreadsheet does not run it; the same after a `;`, which some spreadsheets read as the next cell. A download that breaks off is an error in the browser, never a shorter file.

Looking is recorded too:

| Entry | When |
|---|---|
| `audit.search` | the first page of a search, with the filters |
| `audit.read` | an entry was opened, with its id |
| `audit.export` | a file was made, with the filters |
| `audit.verify` | a check was started |

## Checking it

"Check the trail" walks all chains of the own operator in the archive and says for each service whether it is whole, or the number of the first fault. It also names entries that belong to no chain, and repeats what was found when the entries arrived. It does not read the anchors: an end that was cut off in the archive together with its noted number is found by the script, or when the next entry arrives.

`scripts/verify-audit.sh <service> <slug of the operator>` does more: it walks the chain in the service and the one in the archive, compares both and compares them with the anchors. It works out the hashes with its own code, not with the code that wrote them.

```
$ scripts/verify-audit.sh commerce larkfield
OK 1..1284
compared with the anchors up to 1280, 2026-12-24T08:00:00Z
```

It takes one state of each database and can run while people work. If there is no anchor to compare with, it says so. If it does not say `OK`, follow [the runbook](../runbooks/audit-chain-broken.md).

## What it cannot show

- A change made around Chargeline, directly in a table of the service, leaves no entry.
- Entries of the last hour have no anchor yet. Whoever writes them again in the service and in the archive in that time is not found.
- An entry that was cut off at the end before it reached the archive is found only if the service still knows the higher number.
- The trail proves that nothing was altered later. It does not prove that the person behind a username was the one at the keyboard.

## Changes outside the database

Staff logins live in Keycloak, which cannot take part in a transaction. There the entry is committed first and Keycloak is called after it. If Keycloak refuses or does not answer, a second entry with `.failed` follows. `user.change` without `.failed` means it was done; with `.failed` the login has to be looked at, because Keycloak may have done a part before it stopped answering.

Keycloak cannot refuse a change because the login has changed since it was read. `If-Match` catches a second administrator who works with an older page, but not two saves in the same instant: both are accepted, both leave an entry, and the login shows which one came last.

The same holds for sending a dead letter again: the entry says that it was asked for and why.

## What leaves no entry

The build fails when an endpoint that writes does not reach the audit trail. The exceptions stand by name in `LayerRules`, each with its reason. Sign-in and sign-out are recorded by Keycloak.

A dead letter that cannot be read, or that names an operator nobody knows, belongs to no chain. Who sent it again, and why, is in the log of the service.

## Writing one

```java
audit.record(
    Change.of("offer.publish", "offer", offer.code())
        .because(reason)
        .from(Map.of("state", "draft"))
        .to(Map.of("state", "live", "contact", new Change.Secret(phone))));
```

Call it at the end of the transaction, once with all changes: a list costs as much as one entry, and the other changes of the operator in this service wait until the commit.
