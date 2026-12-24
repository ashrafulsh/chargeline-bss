# A service fails too often

## What people see

- Pages say "Something went wrong" with a trace id, or that a service does not answer.
- The alert "A service fails too often" names the service. More than 5 of 100 requests ended with a status of 500 or more for five minutes.

## Find the cause

1. Open the dashboard "Service overview" and choose the service. The table with the slowest routes often shows the route that has the fault.
2. Take a trace id from a person who saw the fault, or from the log of the service. Every line that belongs to one request carries the same `traceId`:

```
scripts/stack.sh logs <service> all | grep '"status":5'
scripts/stack.sh logs <service> all | grep <trace id>
```

3. Open the trace in Grafana (Explore, Tempo, paste the id). The span that is marked as failed shows where it began: in the service itself, in its database or in a service behind it.

| What the trace or the log says | Where to go on |
|---|---|
| `database cannot be reached`, or a query that waits | [database-pool-full.md](database-pool-full.md), then `scripts/stack.sh status` |
| `a service behind the gateway does not answer` | the named service: is it running, does it restart |
| `Keycloak does not answer` | [login-down.md](login-down.md) |
| an error with a stack trace | a fault in the code: keep the trace id and the lines for the report |

## Repair

A service that restarts again and again has too little memory or cannot reach what it needs at its start; the first lines of its log say which. If the fault came with a new version, go back to the version before.

## Afterwards

The alert ends by itself when fewer than 5 of 100 requests fail for a while.
