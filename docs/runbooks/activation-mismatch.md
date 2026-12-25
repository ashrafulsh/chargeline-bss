# The network and Chargeline disagree about a line

The case says **Network disagrees**. The network refused a step because its own picture of the line is another one: the line is missing there, or it is active with another number or card.

## Find out who is right

Open the case. It shows the line, every answer of the network and the steps of the order. Then ask the network about the line. In the demo, with the id of the operator and of the line:

```
docker exec chargeline-bss-commerce-1 wget -q -O - http://sandbox:21007/network/<operator>/subscribers/<line>
```

And what Chargeline believes, in the database `commerce`:

```sql
select state, suspension_reasons, sent_seq, net_seq, sent_barred, net_barred from subscription where id = '<line>';
```

`net_seq` is the newest command that the network has confirmed. While it is lower than `sent_seq`, an answer is missing.

## Repair

| The network says | Do |
|---|---|
| the line is as the order wants it | **Mark as done**, with the number of the ticket in which the network confirmed it |
| the line is not as the order wants it, and the order adds or changes something | **Roll back**, then order it again |
| the line is missing although it was active | have the network load it again, then **Try again** |

**Mark as done** makes Chargeline believe the network without asking it. If the network does not have it, a customer pays for a line that does not work. Never use it to empty the list.

A step that suspends, opens or ends a line has no **Roll back**. It can only go forward.

## Afterwards

The case is solved and `net_seq` equals `sent_seq`. The audit trail keeps the reason and the proof under `fallout.repair`.
