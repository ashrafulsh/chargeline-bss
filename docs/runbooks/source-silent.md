# A source sends no files, or one is missing

## What people see

- "A source sends no files" fires: nothing arrived for more than twice the time between two files of that source.
- "A file of a source is missing" fires: a number was left out more than 2 hours ago. File 44 came after file 42, and 43 is still away.

Usage that never arrives is never billed. Live charging goes on and does not need these files.

## Find the cause

The page "Usage files" shows each source with its last file, its last number and the missing numbers. The same in the database:

```
docker exec chargeline-bss-postgres-1 psql -U postgres -d mediation -c "select s.code, s.state, s.last_file_seq, s.last_file_at, s.expected_every_minutes, g.from_seq, g.to_seq, g.opened_at from usage_source s left join file_gap g on g.tenant_id = s.tenant_id and g.source_id = s.id order by s.code, g.from_seq"
```

Files that arrived and were not used:

```
docker exec chargeline-bss-postgres-1 psql -U postgres -d mediation -c "select f.file_name, f.file_seq, f.state, f.reject_reason, f.reject_line, f.received_at from usage_file f where f.state <> 'DONE' order by f.received_at desc limit 20"
```

| Picture | Meaning | Repair |
|---|---|---|
| no new file, no refusal | the source does not send, or its files do not reach the upload | ask its people. They keep the files and can send them later, also many at once |
| the newest file is `REJECTED` | it came but cannot be used. Its number counts as missing again | the reason and the line are on the page. The source makes the file again **with the same number** |
| files stay `RECEIVED` or `PROCESSING` | nobody reads them | look at the queue `mediation.file` and at the health of `mediation`, see [messages-waiting.md](messages-waiting.md) |
| the upload answers 507 | the volume of the files is full | make room for the volume `mediation-data`, then send the file again |
| a number will never come | the source lost the file | say so in writing to finance: this usage is not billed. Have the source send an empty file with that number: a header, and the trailer `T\|0\|0` |

In the demo nobody sends files. `load/usagegen --file 1000` writes one with the next number, and "Upload file" takes it.

## Repair

Files may come in any order. An old one closes its gap and is used like any other. A file that is sent twice does no harm: the same content gives 409, and records that are known already count as duplicates.

A source that is switched off for good gets the state `INACTIVE` in `usage_source`. It is no longer watched, and its files are refused.

## Afterwards

`cl_med_source_silence_ratio` is below 1 and `cl_med_gap_age_seconds` is 0 for the source.
