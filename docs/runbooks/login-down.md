# Nobody can sign in

## What people see

| Page or answer | Cause |
|---|---|
| "Nobody can sign in right now" | Keycloak does not answer the gateway |
| "Everybody has been signed out", or 503 `sessions.unavailable` | Redis does not answer the gateway |
| "The sign-in did not finish" for everybody | the client secret differs, or the clocks differ by more than a minute |
| "The sign-in did not finish" each time in Safari, on `http://localhost` | Safari keeps no `Secure` cookie without HTTPS; use Chrome or Firefox |
| 503 `login.unavailable` after a few minutes of work | Keycloak is away and access tokens end |

## Check

```
scripts/stack.sh status
scripts/stack.sh logs keycloak
scripts/stack.sh logs redis
scripts/stack.sh logs gateway
curl -s http://127.0.0.1:21016/realms/chargeline/.well-known/openid-configuration
```

The gateway logs `Keycloak does not answer`, `the session store does not answer` or `an access token could not be renewed`, each with the reason.

## Repair

**Keycloak is away.** Start it again with `scripts/stack.sh up <profile> --no-build`, with the profile that was running (`core` or `full`). People who are signed in go on while their access token lasts, up to 5 minutes. Nothing has to be done in the gateway.

**Redis is away.** Start it the same way. The sessions are only in Redis, so people may have to sign in again. Charging goes on: it keeps only copies for the screen there and reads the database instead. It does not start while Redis is away.

**The client secret differs.** The file `.local/secrets/keycloak_gateway_client` is read by both sides at their start. Keycloak takes it over only when it creates the realm. If the file was made again, set the same value in the client `chargeline-gateway` in the Keycloak console, then restart the gateway.

**Orders of prepaid extras wait and nothing else fails.** Commerce cannot sign in at charging. The same is true for `.local/secrets/keycloak_commerce_client` and the client `chargeline-commerce`. A realm from before balances has neither this client nor the role `svc-commerce`.

**Only the staff list fails.** The same is true for `.local/secrets/keycloak_users_client` and the client `chargeline-users`. The log of commerce says `the login service did not do what was asked` with the reason: `invalid_client` or `unauthorized_client` means the secret differs, `401 UNAUTHORIZED` that the client lost the scope `kc-admin-api`, `403 FORBIDDEN` that its service account lost the roles `manage-users` and `view-realm`. A realm that is older than the staff list has no client `chargeline-users` at all, because Keycloak reads `realm.json` only when it creates the realm: create the client in the console as `realm.json` describes it. In a demo stack without own data it is quicker to remove the volume `chargeline-bss_keycloak-data` and start again.

**Everybody has to sign in again after an update of the gateway.** This is expected. A session that the older version stored may not be readable for the new one; the gateway then ends it.

## Afterwards

Sign in as one person without a one-time code and one with it.
