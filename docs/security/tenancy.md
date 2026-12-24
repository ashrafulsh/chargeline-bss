# Tenants

Several operators use one installation. The database keeps their rows apart, also when the code forgets to.

## In the database

- Every table with a `tenant_id` has row level security, enabled and forced. The migration that creates the table calls `enable_tenant_rls('<table>')`.
- The policy compares `tenant_id` with the setting `app.tenant_id`. Without the setting a query sees no row and a write is refused.
- A service connects with a role that owns no table and cannot bypass row level security. Migrations use a second role.
- `RlsCoverage` reads the catalog of each service database in the tests and fails when a table with a `tenant_id` is not protected. The outbox and inbox tables are the only exceptions, because one relay reads them for all tenants.
- A partition is not protected by the policy of its parent when it is read directly. The service role therefore has no right on a partition.

## In the code

`TenantContext` holds the tenant of the running call. The transaction manager writes it into `app.tenant_id` as the first statement of every transaction, for that transaction only. The next user of the same connection does not inherit it. Change the tenant only outside a transaction: a transaction that is already open keeps the one it started with.

Each endpoint names where its tenant comes from with `@TenantSource`. A test fails for an endpoint without one.

| Kind | Tenant comes from |
|---|---|
| `TOKEN` | the claim `tenant_id` of the signed-in person |
| `SIGNED_LINK` | a link that we signed ourselves; another kind of link or a changed one is refused before any query |
| `SLUG` | the short name in the address, before the login; it only says where to search and gives no right |
| `SERVICE_PATH` | the path below `/internal`, only for a service with one of the roles named for that path; the gateway does not route it |
| `PLATFORM` | none; only `platform-admin`, and tenant tables look empty |
| `NONE` | none; health, login and logout |

A header, a query value or a body never sets the tenant.

## A new tenant

```
scripts/tenant.sh create <slug> <name> <currency> <zone> <number prefix>
```

The script writes the same id into the `tenant` table of every service database and creates the first administrator, who must choose a password at the first sign-in. It stops when a database does not answer. A database whose service has never run has no tables yet; the script names it and goes on. The service `insight` only runs in the profile `full`. The number prefix, such as `LK`, begins every number the operator gives: `LK-100001`. Run the script again afterwards: rows that exist are kept, missing ones are added.

`scripts/tenant.sh close <slug>` closes a tenant in every database. From then on its tokens get 403 `tenant.not-active`.
