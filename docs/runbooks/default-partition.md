# Rows outside the months

## What people see

The metric `cl_default_partition_rows` is above 0 for a `table`. Some large tables are split by month. A row whose month has no part of its own yet goes to the part `<table>_rest`. Nothing is lost and every query still finds it, but queries by time get slower and old months cannot be put away as one piece.

## Why it happens

Each service makes the months from four back to three ahead, at its start and then every hour.

| Cause | Sign |
|---|---|
| the job does not run | the log of the service says so every hour |
| the row has a date far away | its month is more than three ahead or four back |

## Check

```
docker exec chargeline-bss-postgres-1 psql -U postgres -d <service> -c "select * from rows_outside_the_months()"
scripts/stack.sh logs <service>
```

## Repair

**The job failed.** Repair what the log names and restart the service. The job makes the missing months and moves the rows into them, in one transaction for each month.

**A date is far away.** If it is right, make its month by hand; the rows move by themselves:

```
docker exec chargeline-bss-postgres-1 psql -U postgres -d <service> -c "select ensure_month_partitions('<table>', '2027-06-01', '2027-06-01')"
```

If it is wrong, correct the record the way its feature allows. Do not delete the row.

## Afterwards

The metric is back to 0 within a minute.
