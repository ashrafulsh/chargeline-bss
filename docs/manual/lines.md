# Lines, phone numbers and SIM cards

For agents, supervisors and order operators. In the demo sign in as `nadia.agent`, for the imports as `emil.orders`.

## Find a line

Open the customer, then **Accounts**. The lines stand under their account. Choose the number to open the line. Who has only the number opens **Phone numbers** and writes its last digits; a number in use leads to its line.

## Work on a line

The page of a line shows only what is possible now.

| Button | Does |
|---|---|
| Change plan | another offer, now or with the next period. While a change waits, a second one is refused |
| Add an extra | starts now and ends with the period |
| Suspend | nobody can use the line. Choose the reason; suspected fraud needs a supervisor |
| Resume | takes one reason away. The line works again when none is left |
| End line | now, or after a day you choose |
| Take back the end | as long as the day has not passed |

Each button makes an order. While it runs, the page names it under **Being changed by** and follows it by itself. A change that comes later stands under **Waits for its day**.

While the network has not confirmed a change yet, "being applied" stands beside the state, on the page of the line and in the list.

"Unpaid bill" is set and lifted by billing only.

An extra line can need another one, for example Field 35. When a change would leave it alone, the page names the lines to change or end first.

An ended line never comes back. When it was the last one of its account, the account goes to final billing.

## Import numbers and SIM cards

**Import numbers** and **Import SIM cards** take a CSV file with up to 10,000 lines. The dialog shows what the first line reads. When a line is wrong, nothing is imported, and the dialog names up to 100 lines to repair. Numbers that are in stock already are counted and left as they are.

| State | Means |
|---|---|
| Free | can be given to a line |
| Held | somebody picked it within the last 30 minutes |
| In use | belongs to a line |
| Resting | its line ended less than 90 days ago |
| Retired | never used again |

More about the rules is in [domain/subscription.md](../domain/subscription.md).
