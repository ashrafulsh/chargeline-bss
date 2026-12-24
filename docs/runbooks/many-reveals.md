# One person looks at many private values

The alert fires when one staff login shows more than 20 hidden values within an hour. After 30 the service refuses with 429 `reveal.limit` until an hour has passed.

## Check

The audit trail has one entry `customer.reveal` for each value, with the person, the reason, the field and the customer. In the console open Audit and filter by the action `customer.reveal` and the last hour.

1. Is it one person or several? The limit counts each person.
2. Do the customers belong together, for example one group of companies that moved? Then the work explains it.
3. Is the reason always the same, and are the customers unrelated? Ask the person and their supervisor.

## Repair

**The work explains it.** Nothing has to be done. The person waits, or a colleague takes over.

**Nobody can explain it.** Lock the login in Staff. The person is signed out within 5 minutes. Keep the entries of the audit trail for whoever looks into it: they show which values were seen. They do not show the values.

## Afterwards

The alert ends by itself an hour after the last value above 20.
