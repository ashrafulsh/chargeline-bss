# Orders

For agents and supervisors. In the demo sign in as `nadia.agent`, for a release as `otto.supervisor`.

## Order lines for a customer

1. Open the customer, then **Accounts**, and choose **New order** above the lines.
2. Choose **Add a line**. Pick the offer. For a mobile line pick a number and a SIM card; write the last digits to find a certain one. For broadband write the access at the address.
3. Add more lines the same way. An offer that needs another one says so, for example an extra line that needs Field 35.
4. Read the prices to the customer: what is paid **now** and what comes **each month**.
5. Choose **Submit order**.

Everything is kept while you work. Numbers and cards are held for 30 minutes; the draft stays in **Orders** for 7 days.

## When the order is not sent

The reason stands beside the item it belongs to.

| It says | Do |
|---|---|
| The hold on this number has ended | choose one of the numbers beside the item |
| The price changed | read the new price to the customer, then submit again |
| Another order works on this line | choose **Open that order** and wait until it is done |
| Another order took what these items had | the rest is saved; choose **Change** and pick another number or card |

## Follow an order

**Orders** shows the newest first. Choose a state to see, for example, everything that waits for credit. The page of an order shows its items, their prices and the steps from left to right. A step below another item that has to come first says so.

## Orders that wait for credit

When the account would owe more than its credit limit allows, the order waits. A supervisor opens it, chooses **Release order** and writes the reason. The reason is kept in the audit trail.

More about the rules is in [domain/orders.md](../domain/orders.md).
