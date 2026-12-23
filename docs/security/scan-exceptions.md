# Findings of the code scans that are excused

A high finding stops a merge unless it is listed here with a date, a reason and a test that proves the reason. Findings of Semgrep are listed in `config/semgrep/exceptions.txt`, because the scan reads that file; each entry is valid for one rule in one file.

## CodeQL

| Rule | Where | Since | Why it is no fault | Proven by |
|---|---|---|---|---|
| `java/spring-disabled-csrf-protection` | `IdentityAutoConfiguration`, the services | 2026-12-23 | A foreign page can only misuse what a browser sends by itself. A service accepts nothing but the access token in the `Authorization` header, has no session and reads no cookie. | `TenantSourceIT.whatABrowserSendsByItselfNeverSignsIn` |
| `java/spring-disabled-csrf-protection` | `BrowserSecurity.openPart`, the gateway | 2026-12-23 | This part serves the pages and the health check. It knows no session and passes nothing on. Everything below `/api` and `/auth` has the protection switched on; only the signed logout message of Keycloak is free of it. | `CsrfIT` |
| `java/log-injection` | `DeadLetterController.replay`, `platform-messaging` | 2026-12-24 | The line is written only after the reason passed a pattern without control characters, line separators and marks that turn the direction of a text, and only when the id is the one of a kept dead letter. The scan does not follow a compiled pattern. | `DeadLettersIT.aStrangeIdOrRequestIsRefused` |

## Gitleaks

Listed in `.gitleaksignore`. Each entry is valid for one line of one commit, so the same text in a new commit is found again.

| Rule | Where | Since | Why it is no secret | Proven by |
|---|---|---|---|---|
| `generic-api-key` | `web/src/users/UsersPage.test.tsx`, two lines | 2026-12-23 | An invented password in the made-up answer to "create a login". It was never the password of any login; Keycloak gets a random one each time. | The test answers the call itself and talks to no server |

Look at an entry again when its class changes: a service that starts to read a cookie, or a new path outside `/api` that accepts writes, ends the excuse.
