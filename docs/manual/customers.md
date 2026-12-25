# Customers

For agents and their supervisors. In the demo sign in as `nadia.agent`, or as `otto.supervisor` to see private values.

## Find a customer

Open **Customers** and write the beginning of the name or of the account number. To search by email address write the whole address: addresses are stored in a sealed form, so a part of one finds nobody.

## Make a new customer

**New customer** asks in three steps.

1. **Customer**: a person or an organisation, and the name. A person needs a birth date for a postpaid account. An organisation can belong to another one, up to three levels.
2. **Contact**: email address, phone number and postal address. Each may stay empty.
3. **Account**: postpaid, prepaid, or none yet. The period begins on the day you give; in a shorter month on its last day.

When the email address or the document number is known already, nothing is created. The page names the customers who have it. Open them first. If this really is somebody else, tick **Yes, create another customer** and create once more.

## Private values

Birth date, document number and contacts are hidden. A supervisor chooses **Show** beside a value and gives a reason. The name of the supervisor, the time and the reason go into the audit trail. Each person can do this 30 times in an hour.

"Cannot be read" means that the stored value does not fit its key. Tell your administrator; the rest of the page works.

## Accounts

A customer can have several accounts, each with its own number, period and terms. Currency, time zone and kind never change; to move from prepaid to postpaid open a second account. A new postpaid account has a credit limit of 200.00. You can lower it; only a supervisor raises it or opens an account with more.

A new day for the period counts from the end of the running one. Until then the page shows both.

| State | Means |
|---|---|
| Open | can have lines |
| Final billing | has no line any more and waits for its last bill. It can be opened again |
| Closed | for good |

## Close and erase

**Close customer** works when every account is closed. A closed customer stays readable.

A supervisor can then choose **Erase personal data**. The dialog says what goes and what stays, asks for a reason and for the name. Nobody can bring the data back. See [data-inventory.md](../security/data-inventory.md).
