# An audit chain is broken

## What people see

- The page "Audit trail" answers "The trail is not whole" after "Check the trail", with a service and the number of an entry.
- `scripts/verify-audit.sh` prints `BROKEN at <number>: <what>` and ends with 1.
- The alert "The audit trail is not whole" fires. It ends by itself 24 hours after the last finding, whether or not somebody looked. The log of insight says which chain of which operator broke, and where.

This is a security incident until the opposite is proven. Somebody with the rights of the database owner may have changed the trail.

## First

1. Do not restore, correct or delete anything. Each of these destroys evidence.
2. Make a copy of the databases of the service and of insight, and of the folder with the anchors.
3. Tell the person who is responsible for security, with the output of the script.

## Find out which copy is right

The trail exists in three places: the service, the archive in insight and the anchors, which hold the last hash of each chain once an hour.

```
scripts/verify-audit.sh <service> <slug of the operator>
scripts/stack.sh logs insight
```

| Output | Meaning | Where to look |
|---|---|---|
| `the entry does not fit its hash in <service>` | a field or a hash was changed in the service | the archive still holds the first version |
| `the entry does not fit its hash in the archive` | the same in the archive, or the entry arrived changed | the service holds the first version |
| `the entry is missing in …`, `… missing at the end in …` | an entry was deleted | the other place still holds it |
| `the number is there twice in …` | a second entry was added under a used number | compare both with the other place |
| `the entry lies behind the end of the chain in …`, on the page "belongs to no chain" | an entry was added by hand, not by Chargeline | the other place does not hold it |
| `the end of the chain has another hash in …` | the noted end of the chain was changed | the last entry in both places |
| `the archive has another entry than the service` | one of the two was written again with new hashes | the anchors decide: the copy with the hash of the anchor is the old one |
| `the archive has the entry, the service has not` | the end was cut off in the service, or the service was restored from an older backup | ask whether there was a restore |
| `the anchor of <time> has another hash than …` | that place was written again after that time. The fault lies at this number or before it | the other place, and a backup from before that time |
| `the anchor of <time> knows the entry, … has not` | the end was cut off there after that time | the other place, and a backup from before that time |

Two lines are no fault, but look at them:

- `entries are still on their way to the archive`. If the number does not fall, see [messages-waiting.md](messages-waiting.md).
- `no anchor to compare with`, or `line … cannot be read`. A chain without an anchor is expected only in its first hour. Later it means that the folder is wrong, that files are missing, or that `cl_audit_anchor_failures_total` is above 0.

To read one entry in both places:

```
docker exec chargeline-bss-postgres-1 psql -U postgres -d <service> -c "select * from audit_entry where tenant_id = '<operator>' and seq = <number>"
docker exec chargeline-bss-postgres-1 psql -U postgres -d insight -c "select * from audit_archive where tenant_id = '<operator>' and service = '<service>' and seq = <number>"
```

## Causes that are no attack

- A service was restored from a backup. It writes numbers again that the archive already has. The check says `CHANGED` or `REPEATED` from the number of the backup on.
- Somebody ran a correction by hand as the database owner.

## Afterwards

A broken chain stays broken: a repair would look the same as an attack. Write down the number, the cause and the person who decided. Entries after the broken one are still chained to each other, and the script names only the first fault.
