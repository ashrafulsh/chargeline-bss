# The file format clg-csv-1

One file is what a source, such as a packet gateway, measured in one interval. It is an own format of Chargeline: UTF-8 text, fields split by `|`, one record on each line.

```
H|clg-csv-1|LK-PGW-01|000042|2027-01-16T09:00:00Z
R|rec-000001|SUPI|imsi-001010000000001|10|2027-01-16T08:00:00Z|600|1048576|4194304||00101|ch-77001|1|F
R|rec-000002|MSISDN|+9995550100|30|2027-01-16T08:05:00Z|125|||125|00101|ch-77002|1|F
T|2|5243005
```

## Header, the first line

| Field | Meaning |
|---|---|
| `H` | the kind of the line |
| format | `clg-csv-1` |
| source | the code of the source. The source must be set up for this format |
| number | 1 to 18 digits. Each source counts its files; a number that is left out shows up as a missing file |
| made at | when the file was made, UTC, such as `2027-01-16T09:00:00Z` |

## Record

| # | Field | Values |
|---|---|---|
| 1 | `R` | the kind of the line |
| 2 | record id | 1 to 64 of `A-Z a-z 0-9 . _ : / -`. The source gives each record an id once, for ever |
| 3 | kind of identifier | `SUPI`, `MSISDN` or `ACCESS_REF` |
| 4 | identifier | 1 to 40 visible ASCII characters |
| 5 | rating group | `10`, `20`, `30`, `40`, `50` or `90` |
| 6 | start | UTC with `Z`, at most 6 digits after the second |
| 7 | duration | 0 to 86,400 seconds |
| 8 | bytes up | whole number or empty |
| 9 | bytes down | whole number or empty |
| 10 | other units | seconds of a call or number of messages, or empty |
| 11 | serving network | 5 or 6 digits, or empty |
| 12 | charging id | 1 to 60 visible ASCII characters. Needed when the source is marked as `overlaps_live`, because the same traffic is charged live too |
| 13 | part | 1 or more. A long session is reported in parts, each with the same record id |
| 14 | last | `F`: no part comes after this one. `P`: more parts follow |

At least one of the fields 8 to 10 must be filled. Together they are at most 2^53.

## Trailer, the last line

`T`, the number of records, and the sum of all bytes up, bytes down and other units. In the example 1,048,576 + 4,194,304 + 125 = 5,243,005. The trailer shows that the file arrived whole. Text that is not a number counts as 0 in the sum.

## What is refused as a whole

The file gets the state `REJECTED` with a reason and a line, and **no record of it is used**.

| Reason | When |
|---|---|
| `FILE_HEADER_INVALID` | the first line is no header, or its number or time cannot be read |
| `FILE_FORMAT_WRONG`, `FILE_SOURCE_WRONG` | the header names another format or source than the source is set up for |
| `FILE_LINE_INVALID` | a line has another number of fields, begins with another letter, is empty or has a control character |
| `FILE_LINE_TOO_LONG` | a line has more than 4,096 bytes |
| `FILE_NOT_UTF8` | the bytes are no UTF-8 |
| `FILE_TRAILER_MISSING`, `FILE_TRAILER_MISMATCH` | the file was cut off, or count or sum differ |
| `FILE_LINE_AFTER_TRAILER` | something follows the trailer |

A `|` cannot be part of a value, there is no escape for it: such a line has too many fields. A byte order mark at the start is refused, because the first line then does not begin with `H`. Lines may end with `\n` or `\r\n`.

A record with a wrong **value**, such as a duration of a week, does not stop the file. It goes to suspense with the reason `BAD_VALUE`. See [mediation](../domain/mediation.md).

A file may have 64 MiB. An invented file for a running stack is made by `load/usagegen --file 1000 --dup 30 --unknown 20`.
