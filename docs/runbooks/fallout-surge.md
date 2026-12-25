# Many orders are stuck for one reason

One of two alerts brought you here:

- **Many orders are stuck for one reason**: more than 20 orders got the same code within 15 minutes. That is one fault, not 20 customers.
- **A stuck order is past its time**: a case was due and nobody has repaired it. The limit is 4 hours for a consumer, 2 hours for a business, and 1 hour when a line should be open again.

Customers do not lose anything by waiting: a line that is not active is not billed.

## Find the cause

Open **Stuck orders** and filter by the reason.

| Reason | Probable cause |
|---|---|
| No answer (`TECH-EXHAUSTED`) | the network is down, slow, or cannot be reached from commerce. When the stuck step is "Take the price from the wallet", charging is, or its login; see [login-down.md](login-down.md) |
| Speed unknown (`NET-422-PROFILE`) | an offer was published with a speed that the network does not know |
| Number refused (`NET-409-NUMBER`) | a block of numbers was imported that is not routed to this network yet |
| SIM card refused (`NET-409-SIM`) | a delivery of cards was imported that the network has not loaded |
| Line is busy (`LINE-BUSY`) | an older order on the same line is stuck; solve that one first |
| Network disagrees (`STATE-MISMATCH`) | see [activation-mismatch.md](activation-mismatch.md) |

Does the network answer? In the demo:

```
docker exec chargeline-bss-commerce-1 wget -q -O - http://sandbox:21007/actuator/health
```

How many wait, and since when? Ask the database `commerce` as its superuser:

```sql
select tenant_id, code, count(*), min(opened_at) from fallout_case where state <> 'RESOLVED' group by 1, 2 order by 3 desc;
```

## Repair

1. Repair the cause first. A retry before that only fills the list again.
2. Filter **Stuck orders** by the reason and choose **Try all again**. It covers the page that is shown, so repeat it until the list is empty. A case that needs another repair stays.
3. While the network is down nothing has to be stopped. New orders wait in the same list.

A command is never applied twice by a retry: commerce first asks the network what became of the last one, and the network answers a repeated command with its first answer.

## Take a release back

A release of commerce from before this feature does not know tasks that run. Before you go back to it, no order may be under way:

1. Stop the sale of new orders.
2. Wait until this query answers 0, and solve what is stuck.

```sql
select count(*) from product_order where state in ('ACKNOWLEDGED', 'IN_PROGRESS', 'PENDING_CANCELLATION');
```

Orders that wait for a day stay `ACKNOWLEDGED`. Note them, cancel them, and enter them again afterwards.

## Afterwards

The queue `network.activation` is empty, and so is its dead letter queue (**Dead letters**, Kind: Jobs). The first alert ends 15 minutes after the last new case.
