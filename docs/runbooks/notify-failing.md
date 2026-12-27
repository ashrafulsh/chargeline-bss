# The network does not take notices

## What people see

- The alert "The network does not take notices" fires. `UNHEARD`: five tries failed. `REFUSED`: the address is not allowed, and nothing was sent.
- A customer with a new plan or new money stays slow or blocked until the network asks again by itself. A line that was ended or suspended goes on until its session ends or expires.

Charging itself goes on. The console shows every notice with its tries on the page of the session.

## Find the cause

```
docker exec chargeline-bss-postgres-1 psql -U postgres -d charging -c "select s.client_id, n.state, n.last_status, count(*), max(n.last_try_at) from session_notice n join charging_session s on s.id = n.session_id where n.asked_at > now() - interval '1 hour' group by 1, 2, 3 order by 4 desc"
```

| Picture | Meaning | Repair |
|---|---|---|
| `REFUSED` | the log names the reason: the address is not below the registered one, leads to an inner address, or points to another address | register the right address with `scripts/tenant.sh network`. An inner address must stand in `NOTIFY_ALLOWED` as `host:port`; put nothing there that is not a network function |
| `UNHEARD` without a status | no connection, or no answer within 5 seconds | the network function is down or a firewall is in between |
| `UNHEARD` with a status of 500 or more | the network function fails | tell its people the time and the session |
| many `UNKNOWN` | the network lost its sessions, for example by a restart | nothing: these sessions are ended and their quota is back |
| many `WAITING` for one client | it is slow. It gets at most two calls at once, so others are not held up | wait, or look at that network function. A notice that finds no place for 30 minutes is given up as `UNHEARD`, with the tries it had |

An address of the machine itself or of its cloud, such as 169.254.169.254, is refused even when it stands in the list.

## Repair

A notice that was given up is not sent again. The session gets its new terms with its next report, or it expires. To stop notices altogether set `NOTIFY_ENABLED=false` and start charging again: no new ones are made, and those that wait stay in the queue `charging.notify` until notices are on again.

## Afterwards

`cl_notify_total{result="TOLD"}` grows again.
