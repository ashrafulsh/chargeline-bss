# Encryption of personal fields

Some fields of a customer are encrypted by the service before they reach the database. Whoever reads the tables, a backup or a replica sees bytes. [data-inventory.md](data-inventory.md) lists which fields these are.

## A value

AES-256-GCM with a new random nonce of 12 bytes for each write:

```
key version (4 bytes) || nonce (12) || ciphertext and tag
```

The associated data is `tenant|table|column|row id`. A value that somebody copies to another row, column or operator cannot be read there. The same address written twice gives different bytes.

## The keys

| Key | Where it lives | What it does |
|---|---|---|
| master key | the secret file `customer_master_key`, 64 hexadecimal digits, made by `scripts/secrets.sh init` | wraps the keys below |
| `charging_master_key` | a secret file of the same kind for `charging` | wraps its own pair of keys there. Only the search key is used: it makes the token of a subscriber nobody knows |
| data key, one for each operator | table `tenant_key`, wrapped | encrypts the fields |
| search key, one for each operator | table `tenant_key`, wrapped | makes the search tokens |

The keys of an operator are made in the transaction that needs them first. When two transactions try at once, one pair is kept and both use it. After the commit the service keeps the opened keys in memory.

Without the master key, or with one that is not 64 hexadecimal digits, `commerce` does not start and names the file. With **another** master key it starts, and every encrypted field says "Cannot be read". See the runbook [field-unreadable.md](../runbooks/field-unreadable.md). Keep a copy of the master key apart from the backups of the database: without it the fields are lost for good.

There is no command yet that changes a key. The version in front of each value and in `tenant_key` is there so that old and new values can stand side by side.

## Finding a customer without reading

An encrypted field cannot be searched. Beside an email address, a phone number and a document number stands a token, HMAC-SHA-256 of the value with the search key of the operator. Before that an email address is trimmed and put in lower case, and spaces and punctuation of a number are left out. Equal values of one operator have equal tokens, so only a whole value finds its customer. The same address has another token at another operator.

Whoever has the tables but not the master key cannot test guesses. They can see that two rows of one operator hold the same value.

## Who sees a value

Pages show `m***@example.com`. A person with `customer.reveal-sensitive` can show one value at a time and gives a reason. The reveal is in the audit trail with the person, the field and the reason, never with the value, and a person can do it 30 times in an hour. More than 20 raise the alert [many-reveals.md](../runbooks/many-reveals.md).

An address is sent in the body of a request, never in its URL, and the page keeps the text of a search out of the address of the browser.
