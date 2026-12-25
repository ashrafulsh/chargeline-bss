# Stuck orders

For the order operator. In the demo sign in as `emil.orders`.

Most orders finish by themselves within seconds. When a step fails and trying again does not help, the order appears in **Stuck orders**. The most urgent one is on top.

## Solve one

1. Open the order in the list. The page says what is wrong, what the network answered and which steps the order has. The red mark shows the step that is stuck.
2. Choose **Take this case**, so nobody else begins with it.
3. Choose a repair. Only those that fit are shown. Write the reason; it is kept in the audit trail.

| Repair | When |
|---|---|
| Try again | the cause is gone: the network answers again, or it knows the speed now |
| Change number | the network refuses the phone number. The customer has to agree to the new one |
| Change SIM card | the network refuses the card. The customer needs the new card |
| Mark as done | the network has done it and only the answer is missing. You need a proof, for example the number of a ticket |
| Roll back | it cannot be done. This item is undone, and every item that waits for it. The rest of the order goes on |

4. Watch the steps. They follow the order while it moves.

## Solve many

When many orders show the same reason, there is one cause. Have it repaired, filter by the reason and choose **Try all again**.

## Until when

| Case | Time |
|---|---|
| consumer | 4 hours |
| business | 2 hours |
| a line that should be open again | 1 hour |

## What cannot be undone

A line that works, a change that applies, and the end of a line once the network was asked for it. Such a step only goes forward.

What to do when the whole network is down stands in [fallout-surge.md](../runbooks/fallout-surge.md).
