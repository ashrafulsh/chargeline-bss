# Changelog

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/). Versions follow [Semantic Versioning](https://semver.org/).

## Unreleased

### Added

- Build with ten modules, architecture rules, coverage floor and format check.
- Container stack with the profiles `core` and `full`, and scripts that start it, make local secrets and refuse to start on a machine that is too small.
- Health endpoints of the six services and the sandbox.
- Gateway routes to commerce, serves the web pages and answers with a problem document when a service is silent.
- API contract of commerce; the server interface and the web client are generated from it, and each build checks the running service against it.
- Continuous integration with unit, integration, image and security jobs.
- Reports with raw data of five experiments on charging, the bill run, the cut-off marker, the network port and generated TM Forum code. The profile `spikes` runs them at full size.
- Shared parts of the web pages with one theme, own fonts and a gallery of every part in every state. The pages load per route, and the build refuses a page that is too heavy. See `docs/design.md`.
- Sign-in with Keycloak through the gateway. The browser holds a session cookie and never a token; roles that handle money or access need a one-time code. See `docs/security/authorization.md`.
- Several operators in one installation. The database refuses rows of another operator, also when a query forgets to filter. See `docs/security/tenancy.md`.
- `scripts/tenant.sh` adds an operator to all services with its first administrator, and makes the demo operators and staff.
- One list of permissions for services, tests and pages. Every endpoint names the one it needs, and the build fails when it does not. The menu shows only what the person may open, and a refused page names what is missing.
- Staff logins: an administrator adds people of the own operator, gives them roles, locks and unlocks them. The first password is shown once.
- Limits at the gateway for calls, logins, body and header size.
- Events and jobs leave through an outbox in the database, so nothing is lost while Kafka or RabbitMQ is away. The platform administrator sees messages that could not be handled and sends them again. See `docs/events.md`.
- The same rules for keys, versions and pages at every endpoint. See `docs/api-rules.md`.
- An audit trail: every change leaves an entry with the person, the role, the reason and the values before and after, in the transaction of the change. The entries of an operator are chained by their hashes, and the build fails for an endpoint that writes without one. See `docs/security/audit.md`.
- The page "Audit trail": find an entry by person, thing, action or day, see the values before and after, export a CSV file and check that nothing was altered. Looking is recorded too.
- A second copy of the audit trail in `insight`, hourly anchors of every chain, and `scripts/verify-audit.sh`, which compares all three.
- Tables that grow by month get their parts by themselves.
- An administrator can correct the name of a staff login.
- One trace from the browser through the gateway, the services and the brokers. Error messages name it, and an entry of the audit trail links to it.
- Logs as JSON with one line per request. Logs and traces carry the route and never the address, and phone numbers, email addresses, SUPIs and card numbers are masked.
- Three dashboards and alerts in the profile `full`, each alert with its runbook. See `docs/observability.md`.
- A product catalog: offers with versions, a list of checks before publishing, planned starts, a comparison of two versions, and the list of what can be sold now. A published version never changes; the database refuses it. See `docs/manual/catalog.md`.
- The demo operators have offers from the start.
- Customers with their accounts and contacts: create in three steps, find by name, account number or whole email address, organisations that belong to others, and a warning before the same person is created twice. See `docs/manual/customers.md`. Only a supervisor raises a credit limit.
- Birth dates, document numbers and contacts are encrypted with a key for each operator. A supervisor shows a value with a reason, and the audit trail keeps who did. See `docs/security/encryption.md`.
- The personal data of a closed customer can be erased. `docs/security/data-inventory.md` lists every personal field and its copies.
- Lines with their offers, states and history; plan changes now or with the next period, extras, suspensions with separate reasons, and ends that can be taken back. Stock of phone numbers and SIM cards with CSV import. See `docs/domain/subscription.md`.
- Orders for new lines: a draft that keeps its numbers, the exact price now and each month before sending, every fault beside its item, a plan of tasks, and a wait for credit that a supervisor ends with a reason. See `docs/domain/orders.md`.
- Orders finish by themselves: their steps run in turn, the network is asked before anything is sent twice, and a late command cannot undo a newer one. An order that is stuck appears in "Stuck orders" with its reason and only the repairs that fit. An order can be cancelled as long as nothing works yet, and what the network has heard is undone first. See `docs/manual/stuck-orders.md`.
- A library that works out what usage costs, which balance pays for it and how much a session may use next, without rounding a session more often than once. See `docs/domain/rating.md`.
- Balances: data, minutes and prepaid money of an account in one model, where every change leaves an entry and a check every hour proves the sums. Each line gets its allowance for the period, a part of it when it starts in the middle, and a prepaid account pays for the period from its wallet. See `docs/domain/balances.md`.
- The tab "Balances" of a customer shows what is left of each balance and every movement. A balance is changed by hand only when a second person approves, on the page "Approvals". See `docs/manual/balances.md`.
- Extras with a one-time price are paid from the wallet of a prepaid account before they are switched on. A wallet that is too small ends the order and keeps its money, and an order that is taken back returns what it took, also when the answer was lost.

### Changed

- A change or the end of a line is an order now. The API answers 202 with the line and names the orders that work on it. A new line comes from an order only; `POST /api/commerce/v1/subscriptions` is gone.
- Times are shown in the zone of the operator, no longer in the zone of the browser.
- Self-care has its own frame without the staff menu.
- Every call to a service needs a signed-in person.
- An unknown address typed in a browser shows the page "Page not found" with status 404. Programs still get a problem document.

### Fixed

- A link that is followed right after typing in a filter opens its page, the filter no longer takes it back.
- An answer that breaks off halfway behind the gateway reaches the browser as an error, no longer as a shorter one that looks whole.
