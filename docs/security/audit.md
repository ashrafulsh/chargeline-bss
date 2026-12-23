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
