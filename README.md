# Chargeline BSS

The business system of a mobile and broadband operator: it sells an offer, turns the order into a working line, charges usage while it happens, bills the rest once a month, collects the money, and proves that nothing was lost on the way.

**State**: under construction. The build, the container stack and one thin path from the browser to the database and the message broker exist. Features are added one pull request at a time; [CHANGELOG.md](CHANGELOG.md) says what is there.

## Quick start

You need Linux, Docker with 10 GiB of memory, Java 25 and Node 24.

```
git clone https://github.com/ashrafulsh/chargeline-bss.git
cd chargeline-bss
scripts/stack.sh up core
```

Then open <http://localhost:21000/console> in Chrome or Firefox and sign in as `nadia.agent`. `scripts/secrets.sh show` prints the passwords of the demo staff, their authenticator keys and the logins of the tools beside it. Safari does not keep the session cookie on an address without HTTPS.

There are two demo operators, Larkfield and Quillon. Roles that handle money or other people's access need a one-time code from an authenticator app.

`stack.sh` checks memory and ports first, makes random passwords in `.local/secrets`, builds the web pages and the images, and returns when every container is healthy. If something is missing it says what it measured and what to do, and starts nothing. All ports are on `127.0.0.1`, between 21000 and 21040.

`scripts/stack.sh down` stops the stack and keeps its data.

## Services

| Service | Port | Job |
|---|---|---|
| gateway | 21000 | the only entry for browsers and partners |
| commerce | 21001 | catalog, customers, orders, subscriptions |
| charging | 21002 | balances and real-time charging |
| mediation | 21004 | intake of usage files and events |
| billing | 21005 | bill runs, invoices, payments, dunning, ledger |
| insight | 21006 | search, audit archive, revenue assurance; profile `full` |
| sandbox | 21007 | plays the network, the payment provider and the message provider |

Why there are six and not one: [ADR-001](docs/adr/ADR-001.md).

## Manual

- [Catalog](docs/manual/catalog.md): write, publish and compare offers
- [Customers](docs/manual/customers.md): find, create, close and erase customers, and their accounts
- [Orders](docs/manual/orders.md): order lines, follow and cancel an order
- [Lines](docs/manual/lines.md): change, suspend and end a line, stock of numbers and SIM cards
- [Stuck orders](docs/manual/stuck-orders.md): repair an order that cannot go on

## Security

- [Sign-in and access](docs/security/authorization.md)
- [How the rows of the operators are kept apart](docs/security/tenancy.md)
- [Personal data: every field, its purpose, how long it stays](docs/security/data-inventory.md)
- [How personal fields are encrypted](docs/security/encryption.md)
- [Excused findings of the code scans](docs/security/scan-exceptions.md)
- Runbook: [nobody can sign in](docs/runbooks/login-down.md)

## Checks

```
scripts/check.sh                    everything
scripts/check.sh --fast             without integration tests
scripts/check.sh --module charging  one module and what it needs
scripts/check.sh --web              types, lint and tests of the web pages
npm --prefix e2e test               browser tests against the running stack
scripts/scan.sh secrets|code|files|images
```

## Limits

- All data is invented. Phone numbers use the unassigned country code 999.
- Payments, network activation, email and SMS go to a sandbox in this repository, not to a real provider.
- The design follows published interfaces and security guidance. It has not been audited or certified.

## Licence

[Apache-2.0](LICENSE). Libraries and their licences are listed in [THIRD_PARTY_NOTICES](THIRD_PARTY_NOTICES). To report a security problem see [SECURITY.md](SECURITY.md).
