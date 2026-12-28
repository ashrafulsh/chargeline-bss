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
| `msisdn.number`, `sim_card.supi`, `sim_card.iccid` | to connect a line with the network and to bill it. A person only through a line | row level security | the stock belongs to the operator and stays | stays; the line leads to a customer without a name |
| `subscription.suspension_reasons`, `restriction` | why a line is blocked: the customer's wish, suspected fraud or an unpaid bill | row level security | while the line exists; each step also in `subscription_status_history` | stays; the same |
| `msisdn.reserved_by`, `subscription_status_history.actor` | who holds a number, who did a step. The username of a member of staff; empty when the customer did it | row level security | 30 minutes; while the line exists | not a customer |
| `subscription.access_ref` | the fixed connection of a line | row level security | while the line exists | stays; the same |
| `product_order`, `product_order_item`, `order_task` | what the customer ordered, at which price and how far it is | row level security | a draft 7 days, a sent order while the account exists | stays; the order leads to a customer without a name |
| `product_order.created_by`, `sim_card.reserved_by` | who began an order or holds a card. The username of a member of staff; empty when the customer did it | row level security | with the order; 30 minutes | not a customer |
| `notification` | which message an account got, when, and how it begins. The beginning has `…` in place of the name; the values are amounts, days and offers. Never an address, never the full text | row level security | while the account exists | stays; the row leads to a customer without a name |
| `notification_template` | the texts of an operator, with placeholders | row level security | for ever, each version | holds nothing about a person |
| `account_receivable_view` | what an account owes, a copy from billing for the credit check | row level security | while the account exists | stays; the same |

| `charged_subscription.supi`, `.msisdn`, `.access_ref` in charging | to find the line that the network asks for. A person only through the line; the name of the customer is not copied | row level security | while the line exists | stays; the line leads to a customer without a name |
| `balance_change_request` in charging | why a balance was changed by hand; the note is free text, the names are usernames or login ids of staff | row level security | while the account exists | stays; a note must not hold personal data |
| `charging_session`, `reservation`, `charging_operation`, `usage_container`, `usage_match`, `rating_counter`, `unfunded_usage` in charging | what the network reported and got, by the id of the line. The subscriber is not stored; for an unknown one only a token | row level security |
| `nf_registration` in charging | network functions and the operator each belongs to. The login of the service cannot read the table, only ask for one client | a function that returns one row |
| `cap_consent` in charging | who agreed that a spending cap is lifted, when and to which text. The login id of the customer or of the member of staff | row level security | while the account exists, as proof | stays; the login leads to a customer without a name |
| `charging_account`, `bucket`, `bucket_threshold`, `balance_entry`, `charge`, `purchase` in charging | the id of the customer; what an account has, paid and used | row level security | while the account exists, for the bills | stays; the same |
| `mapped_line`, `identifier_map` in mediation | which line had a SUPI, a number or a fixed connection from when to when, to find who used it. A person only through the line | row level security | for ever, because late usage belongs to the owner of that time | stays; the line leads to a customer without a name |
| `usage_record` in mediation | when a line used what, how much, in which network. The identifier is not stored, only the ids of line and account | row level security | while the bills need it | stays; the same |
| `suspense_record.raw`, `.fix` in mediation | a record that cannot be used, as the source sent it, with its SUPI, number or fixed connection. Needed for the repair. Opening one is in the audit trail | row level security | with the file | stays; an identifier without a line leads to nobody |
| `usage_file.uploaded_by`, `suspense_discard_request.requested_by`, `.decided_by`, `suspense_record.decided_by` in mediation | who gave a file in, who asked and who decided. The username of a member of staff | row level security | as proof | not a customer |

Account number, cycle day, terms, limit and risk belong to the account and stay, because bills refer to them.

## Copies

| Where | What it holds | Kept |
|---|---|---|
| audit trail and its archive | who changed which field of which customer. Names, birth dates, document numbers, contacts and the phone number of a repaired line only as `*** <HMAC>`. The username of the member of staff in clear, of a customer who signed in only the id of the login. An import of numbers or SIM cards is named after its first line | for ever; an erasure adds an entry and changes none |
| topic `commerce.account.v1` | the name of the customer; the phone number, SUPI or fixed access of a line, its state and whether it is blocked, never the reason. Never a contact, a birth date or a document number | 30 days. An erasure sends a new event for each account; the older ones go when their 30 days are over, not at the same moment |
| topics `charging.charge.v1`, `charging.balance.v1` | amounts, units and the ids of customer, account and line. No name and no number | 45 and 7 days |
| volume `mediation-data` | the usage files as they came, with the SUPI, number or fixed connection and the times of each use. Readable only for the service. No page gives a file back | until the operator deletes them; they are the proof for a bill |
| topic `mediation.usage.v1` | when a line used what, with the ids of account and line, and the network. No name and no identifier | 14 days |
| `outbox_event` | the same events | 3 days after sending |
| RabbitMQ `notification.send`, `notification.urgent` | only the id of a message | until it is sent |
| the provider of email and SMS | the address, the name and the full text of each message. The service gives them away just before the call and keeps no copy. In the demo it is the sandbox, which keeps the newest 20,000 in memory and sends nothing | the terms of the provider; the sandbox until it stops |
| Redis `bal` | amounts and the phone number of a line, for the screen | 5 seconds |
| `idempotency_record` | the answer to a request that created something: the name in clear, contacts with their private part replaced; of a line its number, card, access and reasons. Of the request only a hash made with a key that is not in the database, so nobody can test guesses against it | 48 hours |
| logs and traces | no personal field. The route without its values; email addresses and phone numbers that get into a message are masked | see [observability.md](../observability.md) |
| `GET /internal/{tenantId}/export/…` | what the topic holds, for charging, mediation, billing and insight. Only the logins of these services can read it | nothing is stored |
| browser | the pages keep nothing after they are closed. The text of a search is in the history of that tab until it is closed | |

## Erasure

`POST /customers/{id}/erasure`, only for the role `agent-supervisor`, only for a customer that is closed, with a reason and the name typed again. It cannot be taken back. The typed name is in no log and no audit entry.

Bills that were already sent keep the name and address they were sent with until their retention time ends. An assumption of 10 years stands in for the law of the country in which an operator works; check it before real use.

A backup that was made before the erasure still holds the encrypted fields and the name. After a restore, erase the customers again whose entry `customer.erase` is younger than the backup; the archive of the audit trail names them.
