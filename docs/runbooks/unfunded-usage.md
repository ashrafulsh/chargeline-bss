# Usage is not paid by anyone

## What people see

"Usage is not paid by anyone" fires: for one operator, usage worth more than 50.00 at list price was reported within 24 hours and charged to nobody. Customers notice nothing. The operator loses the money.

## Find the cause

The console shows it under "Unfunded usage", with a filter for the day and the reason. Over all operators:

```
docker exec chargeline-bss-postgres-1 psql -U postgres -d charging -c "select tenant_id, reason, rating_group, count(*), sum(units) as units, sum(value_at_list) as value from unfunded_usage where uuid_extract_timestamp(id) > now() - interval '1 day' group by 1, 2, 3 order by value desc nulls last limit 20"
```

The alert counts the day on which usage **arrived**, the console filters by the day of the **use**. A file that comes late can stand under an earlier day there.

| Reason | Usual cause | Repair |
|---|---|---|
| `CAP` | files arrive late, or the network goes on after the last quota | a few are normal. Many from one network function: it ignores `TERMINATE`, tell its people |
| `FUNDS` | the same with a wallet | the same |
| `NO_PRICE` | an offer without a price for this service | add the price in a new version of the offer. This has no value in the alert, since no price is known |
| `NO_LINE` | the subscriber is unknown here | compare the line with the network: [activation-mismatch.md](activation-mismatch.md). It has no value in the alert either |

## Repair

Remove the cause. Rows that exist stay as they are: usage past a cap is never charged afterwards, the customer did not agree to it.

Do not raise the cap of a customer to make the alert go away.

## Afterwards

`cl_unfunded_value_day` falls again within 24 hours.
