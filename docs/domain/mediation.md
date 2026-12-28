# Usage files and suspense

How usage that the network measured comes in, why none of it disappears, and what happens to records that cannot be used. All of it lives in the service `mediation`. It knows lines and no prices: rating a record is the work of `charging`.

## Two ways in

- A **file** in the format [clg-csv-1](../formats/clg-csv-1.md) or [clg-jsonl-1](../formats/clg-jsonl-1.md), `POST /api/mediation/v1/files`, at most 64 MiB.
- A **batch** of 1 to 1,000 records, `POST /api/mediation/v1/usage-events`, answered record by record.

Each file belongs to a **source**, such as a packet gateway. A source has a code, one format, the time between two files, and the mark `overlaps_live`: its traffic is charged live too, so each of its records needs the charging id of the session.

## A file on its way

1. The upload is written to the volume as `<tenant id>/<sha256>`. The operator comes from the login, never from the file.
2. The header is read at once. A wrong header, an unknown source or the same content again (409 `file.already-received` with the id of the first file) is refused before anything is stored.
3. A worker takes the job from the queue `mediation.file` and reads the **whole** file once: every line, the count and the sum in the trailer. One fault refuses the whole file with its reason and line. No record of it is used.
4. It reads the file a second time and takes 1,000 records in one transaction, with the number of the chunk. After a crash it goes on with the chunk that follows the last one that was committed. `KillAndContinueIT` kills the service again and again and finds each record once.

`usage_file` counts for each file, and the database refuses a row that does not add up:

> received = accepted + duplicate + suspended + rejected

`verify_files()` compares these numbers with the records themselves. For a refused file the counts say how many records were read before the fault: they are all rejected, and the source sends the file again.

## Missing files

Each source counts its files. When 44 comes after 42, 44 is used and 43 is noted as missing until it comes. The order does not matter. A refused file leaves its number free, so the source can send a repaired file with the same number.

The time that is watched begins with the last file or batch, or with the day on which the source was set up. See [the runbook](../runbooks/source-silent.md).

## One record

The key of a record is `SHA-256(source | record id | part)`.

| Seen before? | Result |
|---|---|
| no | goes on |
| yes, with the same content | `DUPLICATE`: counted, not used |
| yes, with other content, also on another day | `CONFLICT`: suspense, because one of the two is wrong |

"Before" means records that were accepted. The content is what the source sent, not what somebody repaired.

Then the line is looked up. `identifier_map` knows who had a SUPI, a number or a fixed connection **from when to when**. The owner is the one at the start of the usage:

> A number moves from A to B on 10 January. Usage of 9 January that arrives on the 11th belongs to A.

The map follows `commerce.account.v1`. A line is known from the time of its activation, even when its event arrives late. The topic keeps events for 30 days: a `mediation` that is added to an older system does not know lines that did not change since then. Their usage waits in suspense and is not lost. The database does not let two lines have one identifier at one time.

A record that passes is written to `usage_record` and sent as `usage.normalized`, with the account of that time as the key, in one transaction.

## Suspense

| Reason | Meaning |
|---|---|
| `UNKNOWN_IDENTIFIER` | no line has ever had it. Tried again each hour for 48 hours, because the activation may be on its way |
| `NO_OWNER_AT_TIME` | nobody had it when it was used |
| `UNKNOWN_RATING_GROUP` | no such service |
| `FUTURE_EVENT` | it begins more than 5 minutes from now |
| `TOO_OLD` | it was more than 90 days old when it arrived |
| `BAD_VALUE` | a field cannot be read or is out of its range, or the charging id is missing |
| `CONFLICT` | see above |

`POST /suspense/reprocess` checks up to 10,000 records again, by id or by reason. Identifier and rating group can be corrected for records that are named; what the source sent stays beside it. A record that passes moves from "suspended" to "accepted" in the counts of its file, so they stay in balance.

**Giving usage up needs two people.** Mediation does not know what the usage is worth, and usage that is thrown away is never billed.

- Who holds `mediation.operate` asks, with a note. The records become `DISCARD_ASKED` and can no longer be repaired or asked for twice.
- Who holds `mediation.discard.approve` sees number, reasons, sources, days and units, but no identifier, and decides. Nobody decides about an own request: the service refuses it with 409 `four-eyes`, and so does the table. The database also refuses to give up a record without an approved request.
- Approved records are `DISCARDED` and still count as suspended in their file. After a rejection, or 7 days without an answer, they are open again.

Opening a record shows the identifier of a person. That, the export of the list, each repair and each decision are in the audit trail. The export has no identifiers.

## Counts for other services

Every 15 minutes `mediation` sends `control.total` for each source and day that changed: received, accepted, duplicate, suspended and rejected. Accepted and suspended are counted from the records themselves; duplicates and rejected records are kept nowhere, so they and the received ones come from the counters of the day. The latest message for a source, a day and a measure counts.
