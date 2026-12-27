# Messages do not reach customers

## What people see

- The alert "Messages do not reach customers" fires: more than 5% of the last 15 minutes failed.
- Customers are surprised by a cap or a limit. The page "Messages" of an account shows "Not delivered" with the reason.

Orders and charging go on.

## Find the cause

```
docker exec chargeline-bss-postgres-1 psql -U postgres -d commerce -c "select type, channel, state, reason, count(*), max(created_at) from notification where created_at > now() - interval '1 hour' group by 1, 2, 3, 4 order by 5 desc"
```

| Reason | Meaning | Repair |
|---|---|---|
| `PROVIDER_AWAY` | six tries within about 25 minutes had no answer | the log of commerce names the status. Look at the provider, at our login there and at the address in `chargeline.notifications.provider` |
| `REFUSED` | the provider will not take the message | the log of commerce names the status. Often a wrong address of one customer; when all are refused, the form of our call |
| `NO_ADDRESS` | the customer has no email address and no phone number that fits | add a contact to the customer. With few messages one such customer is enough for the alert |
| `ADDRESS_UNREADABLE` | the address cannot be decrypted | [field-unreadable.md](field-unreadable.md) |
| `VALUE_MISSING` | an event came without a value that the text needs | the log names the value. Change the text, and report the fault |

Many rows in `QUEUED` and none in `SENT`: the worker does not run. Look at the queues `notification.urgent` and `notification.send` and at the log of commerce. A row that is queued for an hour without a result is queued again by itself.

## Repair

A message that was given up is not sent again. When customers must know, write to them in another way; a message about a limit is of little use a day later.

To stop all messages set `NOTIFICATIONS_ENABLED=false` and start commerce again. The events stay in Kafka for 7 days, but what is older than 24 hours when it is on again is not told any more, neither from Kafka nor from the table.

## Afterwards

`cl_notifications_total{result="SENT"}` grows again, and `FAILED` does not.
