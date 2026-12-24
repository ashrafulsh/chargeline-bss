# Catalog

For catalog managers, who write and publish offers, and for everybody who looks one up. In the demo sign in as `lena.catalog`.

## What an offer is

An **offer** has a code, such as `LK-POST-20`, and a kind: postpaid, prepaid, add-on or broadband. Both stay as they are. Everything else belongs to a **version**: name, speed, where and to whom it is sold, prices and allowances.

A published version never changes. A customer who ordered version 1 keeps the prices of version 1, also when version 2 is on sale or version 1 was retired. To change an offer you publish its next version.

| State | Means |
|---|---|
| Draft | is being written; an offer has one draft at most |
| Planned | published, its start is still to come |
| On sale | can be ordered now |
| Ended | a later version took its place |
| Retired | somebody stopped the sale |

## Make a new offer

1. Open **Catalog** and choose **New offer**.
2. Write the code and the name, choose the kind, and choose **Create draft**.
3. Fill in the draft and choose **Save draft**. A new draft is meant for staff who sell to consumers until you choose otherwise. A draft may be unfinished. Only values that cannot be right are refused at once, such as a negative price.
4. Choose **Publish**. The dialog lists every field that keeps the offer from being published. Each entry leads to its field.
5. When every check has passed, the dialog says when the sale starts. Choose **Publish** once more.

## Change an offer

1. Open the offer and choose **Change this offer**. A new draft with the values of the newest version appears.
2. Change it, save it, publish it.

The version now on sale is sold until the new one starts. Leave **Sold from** empty to start at the moment of publishing, or write a day and time in the zone of the operator.

To see what differs, choose a version under **Compare with**.

## Prices and allowances

- Prices are net. Beside a saved monthly or one-time price stands the price with tax.
- A price of 0 means free. An empty monthly or one-time price means that there is none.
- A usage price counts for each started step. *EUR 0.045 for each started 30 s, at least 1 min* means that a call of 10 seconds costs the first minute, which is two steps or EUR 0.09.
- An allowance is used before anything is charged. For the time after it the offer needs a usage price, or the allowance stops the usage when it is empty.
- An add-on names the offers it belongs to under **Needs one of**.

## Stop the sale

Choose **Stop selling** on a version that is on sale or planned. Nobody can order it any more. Customers who have it keep it. It cannot be put back on sale, but a new version can be published.

A version that was replaced keeps the end it got. When you stop a planned version, the one before it still ends at the planned start, and after that nobody can order the offer until you publish another version.

## Who may do what

| | Read | Write drafts | Publish, stop the sale |
|---|---|---|---|
| Catalog manager | yes | yes | yes |
| All other staff of the operator | yes | no | no |
| Partners and subscribers | only what is on sale for them | no | no |
