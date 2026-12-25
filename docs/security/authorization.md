# Sign-in and access

How a person gets in, what the browser holds, and where a call is refused.

## Sign-in

```mermaid
sequenceDiagram
  participant B as Browser
  participant G as Gateway
  participant K as Keycloak
  participant R as Redis
  participant S as Service
  B->>G: GET /auth/login?return=/console
  G->>R: new session with state, code verifier and return page
  G-->>B: 302 to Keycloak
  B->>K: password, and a one-time code for privileged roles
  K-->>B: 302 to /auth/callback with a code
  B->>G: code
  G->>K: code, verifier and client secret
  K-->>G: access, refresh and ID token
  G->>R: tokens, under a new session id
  G-->>B: 302 to the return page, cookie __Host-cl-session
  B->>G: GET /api/commerce/v1/users with the cookie
  G->>S: the same call with the access token
  S->>S: check signature, issuer, audience, time and tenant
```

The browser holds two cookies and no token. After a sign-out a third one, `__Host-cl-ask`, makes the next sign-in ask for the password.

| Cookie | Holds | Flags |
|---|---|---|
| `__Host-cl-session` | a random session number | `Secure`, `HttpOnly`, `SameSite=Lax` |
| `__Host-cl-csrf` | the proof that a write comes from our page | `Secure`, `SameSite=Lax`, readable by our page |

- Every write must repeat the second cookie in the header `X-XSRF-TOKEN`. Without it the answer is 403 `request.foreign`.
- The return page may only be `/console` or `/care` or a page below them. Everything else becomes `/console`.
- The gateway removes `Authorization`, `Cookie` and the proof header that a browser sends before it calls a service.

## Times

| What | How long |
|---|---|
| Access token | 5 minutes; the gateway renews it when less than 30 seconds are left |
| Session without use | 30 minutes |
| Session in total | 8 hours; Keycloak refuses to renew after that |

## How a session ends

| Reason | What happens |
|---|---|
| The person signs out | The session is deleted from Redis and the login at Keycloak ends. The next sign-in in this browser asks for the password, also when Keycloak did not answer during the sign-out |
| A `tenant-admin` changes roles or locks the login | Every login of the person ends |
| An administrator ends the login in Keycloak | Keycloak sends a signed logout message to `/auth/backchannel-logout`; every session of that login is deleted |
| A role is given with `scripts/identity.py` | Every login of the person ends, so a role that needs a one-time code cannot be used without one |
| Keycloak refuses to renew | The session is deleted, the next call gets 401 and the page leads to the login |

An access token that a service already received stays valid until its 5 minutes are over. No service asks Keycloak for each call.

## Roles

The access token names the roles of the person and nothing else that Keycloak knows about them. These roles need a one-time code besides the password: `tenant-admin`, `finance-controller`, `billing-operator`, `agent-supervisor`, `ra-analyst`, `auditor` and `platform-admin`.

`tenant_id` and `customer_id` are attributes that only an administrator can change. When a person tries it through the account page the value stays as it was, and a test proves it.

## Permissions

What a role may do is written once, in `contracts/permissions.yaml`. `scripts/permissions.py` makes the Java list and the list of the web pages from it; a check fails when they differ.

- A method that answers a signed-in person names its permission with `@RequiresPermission`, or says with `@SignedInIsEnough` that every person may call it. The build fails when neither is there, and such a method never runs.
- The check comes after the tenant check and before the body of the request is read.
- The refusal names the missing permission in the member `permission`.
- `/auth/me` tells the pages the operator, the roles and the permissions of the person. The menu and the page "You may not open this page" are made from it. That is help for the eye only: the service decides at every call.
- Some roles hold a permission for a part of the rows only: `own` (a customer) and `sold` (a partner). Such a role is refused by the general check. An endpoint must ask for the part by name before it opens (`partToo = true`), and then it narrows the answer itself. The list of sellable offers is the first one: a customer gets the offers of self-care, a partner those of its own channel, whatever the request says.
- For every guarded endpoint a test calls without a login and with each role that lacks the permission.

`cl_authz_denied_total` counts the refusals per permission.

## The staff list

A `tenant-admin` keeps the logins of the own operator under `/api/commerce/v1/users`. Keycloak stores them; commerce asks it with the client `chargeline-users`.

- A new login always gets the operator of the caller. A value in the request that names another one is not read.
- A login of another operator, of a customer or of nobody answers 404, the same as an unknown id.
- Only the nine staff roles can be given. `platform-admin`, `customer` and `partner-api` cannot.
- The last open `tenant-admin` can neither lose the role nor be locked. When two of them leave at the same moment, both changes are taken back.
- The first password is shown once and must be changed at the first sign-in.
- Whoever gets a role that needs a one-time code and has none must set it up before the next sign-in ends. This also holds for a sign-in that is half finished when the role is given. The Keycloak console does not do this by itself: give the login the required action "Configure OTP" together with the role.
- A write asks Keycloak whether the caller still manages users, because an access token lives up to 5 minutes longer than the right. A locked administrator cannot open the own login again with an older token.
- A change writes only what it names. Of two administrators who change the same login, the second is refused and has to read it again (`If-Match`, see [the rules for endpoints](../api-rules.md)). Keycloak cannot compare and write in one step: when both save within the same moment, the later one wins.
- When Keycloak stops in the middle of a creation, a login without any role can stay behind. Nobody can use it, and creating the same username again after a minute replaces it.
- A lost first password cannot be shown again. Lock that login and create another one.
- Every change ends all sessions of the person, so new roles count from the next sign-in.
- A username is unique over all operators, because they share one realm. "Taken" can therefore mean another operator.

Keycloak cannot limit `chargeline-users` to one operator. The client may change every login of the realm (`manage-users`) and read its settings (`view-realm`, needed to find who holds a role). Commerce makes the difference between operators, and its secret must be kept like an administrator's password.

## Services that call each other

Commerce asks charging to take money from a wallet and to give it back. No person stands behind such a call, so commerce signs in as itself with the client `chargeline-commerce`, which has the one role `svc-commerce`. The paths below `/internal/` need that role, name the operator in the path, and are not reachable through the gateway. No person can get the role: the staff list does not know it.

## Platform administrators

A login with the role `platform-admin` and no operator may use the paths below `/ops/`: at present the dead letters of each service. It cannot read data of an operator there except the content of the messages, in which sensitive fields are shown as `***`. No operator can give this role. It is given in the Keycloak console; the demo stack has `ops.admin`.

## Limits

| What | Limit | Beyond it |
|---|---|---|
| Calls of one person | 100 in 10 seconds | 429 `limit.requests` with `Retry-After` |
| Logins from one address | 20 in a minute (`chargeline.gateway.logins-per-minute`) | the login page says to wait |
| Body of a request | 1 MiB, and its length must be given | 413 `body.too-large`, 411 `body.length-required` |
| Headers of a request | 16 KiB | 400 |
| Answer of a service | 10 seconds | 503 `service-unavailable` |

The counters live in Redis under `cl:rl:`. The address is the one of the connection; a header that claims another address is not read. In the demo stack everybody comes from the address of Docker, so the login limit there is 200.

## Refusals

| Status | Type | Meaning |
|---|---|---|
| 401 | `login.required` | nobody is signed in, or the session has ended |
| 403 | `request.foreign` | a write without the proof header, or a sign-in started from a picture or frame of another page |
| 403 | `access.denied` | signed in, but not allowed, or not allowed any more |
| 400 | `user.invalid` | a value of a staff login is not possible |
| 404 | `user.unknown` | the own operator has no such staff login |
| 409 | `user.name-taken`, `user.last-admin` | the username exists, or nobody would be left who can manage users |
| 412, 428 | `changed-meanwhile`, `if-match-missing` | a change was sent for an older state, or without saying for which |
| 403 | `tenant.not-active` | the operator of the person is closed |
| 429 | `limit.requests` | too many calls, wait as long as `Retry-After` says |
| 503 | `login.unavailable` | Keycloak does not answer and is needed: the access token has ended, a service has no signing keys yet, or the staff list was asked for |
| 503 | `sessions.unavailable` | the session store does not answer |

Every refusal in these tables is a problem document whose `type` starts with `urn:chargeline:problem:`. A request that no rule of Chargeline refused, such as an unknown path or broken JSON, answers with a plain problem document that has the status only.
