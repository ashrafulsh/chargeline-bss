# Personal data

Every field about a person, why it is there, how long it stays and what an erasure does to it. A pull request that adds such a field adds its row here.

## Commerce

| Field | Purpose | Protected by | Kept | Erasure |
|---|---|---|---|---|
| `customer.display_name`, `name_key` | to address the customer and to find them; the second is the same name in lower case for the index | row level security | while the customer exists | reads `Erased customer` |
| `customer.birth_date_enc` | a postpaid account needs an adult; identity check | encrypted | the same | removed |
| `customer.document_enc` | identity check; to notice a second customer | encrypted | the same | removed |
| `customer.document_token` | to find the same document again | HMAC | the same | removed |
| `customer.login_subject` | links a login of self-care to the customer | row level security | the same | removed |
| `contact_point.value_enc` | bills and messages | encrypted | until it is deleted | removed; the kind stays |
| `contact_point.token` | to find a customer by email address, to notice a second one | HMAC | until the contact is deleted | removed |

Account number, cycle day, terms, limit and risk belong to the account and stay, because bills refer to them.

## Copies

| Where | What it holds | Kept |
|---|---|---|
| audit trail and its archive | who changed which field of which customer. Names, birth dates, document numbers and contacts only as `*** <HMAC>`. The username of the member of staff in clear | for ever; an erasure adds an entry and changes none |
| topic `commerce.account.v1` | the name of the customer, never a contact, a birth date or a document number | the newest event of each account. An erasure sends a new one for each account; Kafka removes the older ones when it cleans the topic, not at the same moment |
| `outbox_event` | the same events | 3 days after sending |
| `idempotency_record` | the answer to a request that created something: the name in clear, contacts with their private part replaced. Of the request only a hash made with a key that is not in the database, so nobody can test guesses against it | 48 hours |
| logs and traces | no personal field. The route without its values; email addresses and phone numbers that get into a message are masked | see [observability.md](../observability.md) |
| browser | the pages keep nothing after they are closed. The text of a search is in the history of that tab until it is closed | |

## Erasure

`POST /customers/{id}/erasure`, only for the role `agent-supervisor`, only for a customer that is closed, with a reason and the name typed again. It cannot be taken back. The typed name is in no log and no audit entry.

Bills that were already sent keep the name and address they were sent with until their retention time ends. An assumption of 10 years stands in for the law of the country in which an operator works; check it before real use.

A backup that was made before the erasure still holds the encrypted fields and the name. After a restore, erase the customers again whose entry `customer.erase` is younger than the backup; the archive of the audit trail names them.
