# Free phone numbers are running out

The alert fires when an operator has fewer than 500 numbers in the state Free. New mobile lines need one each; at zero no mobile line can be sold.

## Check

The alert does not say which operator it is, because metrics never hold the id of an operator. The database `commerce` knows. Ask it as its superuser, because everybody else sees only one operator at a time:

```sql
select tenant_id, state, count(*) from msisdn group by tenant_id, state order by 1, 2;
```

1. Are many numbers **Held**? A held number is free again after 30 minutes. Many of them at once point to a program that reserves without selling.
2. Are many **Resting**? They were taken back from ended lines and are free again 90 days after the end.
3. Neither? Then the operator sells more than it imported.

## Repair

Import the next block: **Phone numbers**, **Import**, a CSV file with up to 10,000 numbers. The numbers must have been assigned to the operator by its national authority.

Do not set resting numbers free by hand. Their new owner would get the calls and the login codes of the person before.

## Afterwards

The numbers are counted once a minute. The alert ends by itself with the next count above 500.
