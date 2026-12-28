# The file format clg-jsonl-1

The same content as [clg-csv-1](clg-csv-1.md) with one JSON object on each line. Values, limits, reasons for a refusal and the size limit are the same. This page names only what differs.

```
{"line":"H","format":"clg-jsonl-1","source":"LK-ROAM-01","sequence":"000042","madeAt":"2027-01-16T09:00:00Z"}
{"line":"R","recordId":"rec-000001","identifierKind":"SUPI","identifier":"imsi-001010000000001","ratingGroup":"10","start":"2027-01-16T08:00:00Z","seconds":"600","uplink":"1048576","downlink":"4194304","network":"00101","chargingId":"ch-77001","part":"1","last":"F"}
{"line":"R","recordId":"rec-000002","identifierKind":"MSISDN","identifier":"+9995550100","ratingGroup":"30","start":"2027-01-16T08:05:00Z","seconds":"125","otherUnits":"125","network":"00101","chargingId":"ch-77002","part":"1","last":"F"}
{"line":"T","records":2,"units":5243005}
```

- `line` says what the line is: `H`, `R` or `T`.
- Each value is a text or a whole number. `600` and `"600"` are the same. A fraction, `true`, `null`, a list or an object inside is refused.
- A field without a value may be left out or be an empty text.
- A name that is not in the example or in the list below, or the same name twice, is refused with `FILE_LINE_INVALID`. A spelling mistake must not lose a value in silence.
- The order of the names does not matter.

| Name | Field of clg-csv-1 |
|---|---|
| `recordId`, `identifierKind`, `identifier`, `ratingGroup`, `start`, `seconds` | 2 to 7 |
| `uplink`, `downlink`, `otherUnits` | 8 to 10 |
| `network`, `chargingId`, `part`, `last` | 11 to 14 |

The call `POST /api/mediation/v1/usage-events` takes 1 to 1,000 records with the same names, without a header and a trailer, and answers for each record. There every value is a text.
