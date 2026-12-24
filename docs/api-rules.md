# Rules for every HTTP endpoint

The contracts are in `contracts/openapi`. They are written before the code, and a tool sends thousands of made-up requests to compare the running service with them.

## Who may call

Each method says where its operator comes from (`@TenantSource`) and which permission it needs (`@RequiresPermission`). Without both the build fails. See [sign-in and access](security/authorization.md) and [operators](security/tenancy.md).

## Creating something: `Idempotency-Key`

A `POST` that creates or pays is marked `@Idempotent`. The caller makes up a key of 1 to 64 visible characters for each intention and sends the same key when it repeats the call.

| Call | Answer |
|---|---|
| first one | does the work and keeps the answer for 48 hours |
| same key, same request | the kept answer, with its status, `Location` and `ETag`; nothing is done again |
| same key, other request | 422 `idempotency-key-reused` |
| same key while the first is running | 409 `request-in-progress` |
| no key, or a wrong one | 400 `idempotency-key-missing` |

- A key belongs to one person of one operator.
- Work and answer are stored in one transaction. A refused or failed call stores nothing, so it can be repeated with the same key.
- Such a method changes only the database, and messages go through the outbox. A call to another system would keep the transaction open and could not be taken back.
- `POST /api/commerce/v1/users` is the exception: it works in Keycloak, and its answer holds a password that must not be kept. A second call is refused because the username is taken.

## Changing something: `If-Match`

Whatever can be changed carries an `ETag`. A change sends it back in `If-Match`, so nobody overwrites what they have not seen.

| `If-Match` | Answer |
|---|---|
| the present one | the change is made, the answer has the new `ETag` |
| an older one | 412 `changed-meanwhile` |
| missing | 428 `if-match-missing` |

For a row the `ETag` is its version. A staff login has no row here, so it is made from the lock and the roles. An answer that a page shows in a form also has the value in the field `version`.

## Lists: `limit` and `after`

- `limit` is 1 to 100, without it 25.
- When there is more, the answer has `next`. Send it as `after`. It is signed and belongs to one list of one operator: a changed or foreign one gives 400 `cursor-invalid`.
- A page is found by the position of its last row, not by counting, so page 1,000 is as quick as the first. The order always ends with the id, so no row is shown twice or left out.
- No list answers without a limit.
- One exception: `GET /users` counts, because Keycloak can only do that. A login that is created or removed while somebody turns the pages can be shown twice or left out.

## Refusals

Every refusal is a problem document (`application/problem+json`). When a rule of Chargeline refused, `type` starts with `urn:chargeline:problem:` and `detail` is a sentence a person can use. Faults of single fields are in `errors`, each with a `pointer` to the field and a `detail`; where a program can act on the fault it has a `code` as well, such as `price.missing`. `traceId` names the request in the logs and traces.

A text with a character that PostgreSQL cannot keep (the NUL character) is refused with 400 `text-invalid`, in a body and in a search. No service has to check for it.

A filter that is a number, a day or one of a list of words must have a value. `?state=` gives 400 `parameter-invalid`; it does not mean "all".

## Speed

- The number of calls to the database, to other services and to brokers does not depend on the number of rows. `RoundTrips` counts it in tests, with 1 and with 50 rows.
- `config/semgrep/performance.yaml` refuses a call inside a loop and a read without a limit. `scripts/scan.sh code` first proves the rules with a good and a bad example.
- No connection of the database is held while something outside is asked.
