# A private value cannot be read

## What people see

The page of a customer shows "Cannot be read" in place of a birth date, a document number or a contact. The rest of the page works. Showing the value answers 503 `field.unreadable`.

## Causes

| How much is unreadable | Cause |
|---|---|
| everything, of all operators | the secret file `customer_master_key` is not the one the values were written with |
| everything of one operator | its rows in `tenant_key` were lost or changed |
| single values | the value was changed or copied to another row outside Chargeline |

A service without the file, or with a file that is not 64 hexadecimal digits, does not start at all and says so in its log.

## Check

```
scripts/stack.sh logs commerce
wc -c .local/secrets/customer_master_key
```

## Repair

**Another master key.** Put the old file back and start commerce again. No value was lost. Do not enter values again before that: commerce cannot open the keys of the operator and refuses to store new private values, so nothing gets mixed.

**The keys of an operator.** Restore the rows of `tenant_key` from a backup. A new key cannot open old values.

**Single values.** Restore the row from a backup, or enter the value again. A value that was moved to another row is refused on purpose, so that nobody can read a private value by copying it to a customer that is open to them.

## Afterwards

Keep a copy of `customer_master_key` in a place that is not the backup of the database. Whoever has both can read everything; whoever loses the key has lost every private value.
