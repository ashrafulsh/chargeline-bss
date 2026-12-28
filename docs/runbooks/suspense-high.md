# Many records of a file cannot be used

## What people see

"Many records of a file cannot be used" fires: more than 1% of the records of a file of the last 24 hours are in suspense. They are kept and counted, but nobody is charged for them until they are repaired.

## Find the cause

The tab "Suspense" of the page "Usage files" groups them by reason. By file and reason in the database:

```
docker exec chargeline-bss-postgres-1 psql -U postgres -d mediation -c "select c.code, f.file_name, s.reason, count(*), sum(s.units) from suspense_record s join usage_source c on c.tenant_id = s.tenant_id and c.id = s.source_id left join usage_file f on f.tenant_id = s.tenant_id and f.id = s.file_id where s.state = 'OPEN' group by 1, 2, 3 order by 4 desc limit 20"
```

| Reason | Usual cause | Repair |
|---|---|---|
| `UNKNOWN_IDENTIFIER` | the line was activated a moment ago, or its event is late | wait: it is tried again each hour for 48 hours. If many stay, see whether the consumer `mediation-lines` stands still: [strict-consumer-stopped.md](strict-consumer-stopped.md) |
| `NO_OWNER_AT_TIME` | usage before the activation or after the end of a line | compare the time with the history of the line. A wrong clock at the source shows as many at once |
| `UNKNOWN_RATING_GROUP` | the network has a new service | agree on the group with the network, then repair the records |
| `FUTURE_EVENT` | the clock of the source is wrong | have it corrected. When the time has come, "Try again" takes the records |
| `TOO_OLD` | the file is older than 90 days | cannot be repaired. Ask to discard, or bill it another way |
| `BAD_VALUE` | the source writes a field in another form, or without the charging id | the people of the source repair it and send new records with new ids |
| `CONFLICT` | the source used a record id twice with different content | one of the two is wrong, and only the source can say which. The first one was used |

## Repair

- "Try again" checks all records of a reason once more, at most 10,000 at once.
- One record can get another identifier or rating group. What the source sent stays beside the repair.
- "Ask to discard" needs a second person with the role finance controller. Usage that is discarded is never billed. After 7 days without an answer the records are open again.

## Afterwards

`cl_suspense_open` falls. The alert ends when no file of the last 24 hours has more than 1% in suspense: repaired records leave the count of their file.
