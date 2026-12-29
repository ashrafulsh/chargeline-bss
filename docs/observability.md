# Seeing what the system does

Every request can be followed from the browser through all services, and nothing that is written down on the way says who the customer is.

## Traces

The browser gives each call a `traceparent` header (W3C Trace Context). The gateway, the services, the outbox, Kafka and RabbitMQ pass it on:

```mermaid
flowchart LR
  B[browser] -->|traceparent| G[gateway] -->|traceparent| C[commerce]
  C -->|column headers| O[(outbox_event)]
  O -->|message header| K[Kafka or RabbitMQ]
  K --> I[insight]
```

- A row in the outbox keeps the trace of the change that wrote it. The relay sends many rows at once and makes one span for each trace and destination, never one for each row.
- A batch that a consumer reads gets one span for each trace in it. The queries of the consumer are under that span only when the whole batch belongs to one trace, because a query cannot belong to two.
- A header that is no valid trace is replaced by a new trace. `tracestate` and `baggage` of a caller reach no span, no log line and no message. A caller can choose the id of its trace, but not whether the trace is recorded.
- Work that nobody asked for, such as the hourly check, has no trace.

Every problem document names its trace in `traceId`, and the pages show it under the message. An entry of the audit trail keeps it too, with a link to the trace when `TRACE_ADDRESS` is set.

## Logs

One line is one JSON object (Elastic Common Schema), whatever a user name contains. All lines of a request carry its `traceId`. Each request leaves one line:

```
{"@timestamp":"…","message":"GET /api/commerce/v1/users/{id} 200","route":"/api/commerce/v1/users/{id}","status":200,"ms":14,"traceId":"…"}
```

`scripts/stack.sh logs <service>` shows them. `logs <service> all` shows all that is left: Docker keeps the newest 30 MB of each service, and they are not sent to Loki. An installation with real customers has to collect them, otherwise many requests push the older lines out.

## What is never written down

| Rule | Where |
|---|---|
| Logs and spans carry the route, never the address or the query. A payment link or a sign-in code cannot be read from them | `AccessLog`, `SafeSpan` |
| Spans keep only attributes from a list. A new attribute is dropped until somebody adds it | `SafeSpan` |
| Exceptions in spans keep their class and lose their text | `SafeSpan` |
| Statements keep their `?`; the values are never recorded | `telemetry.yaml` |
| In every text that is left, a SUPI, a phone number, an email address and a card number become `***` | `Masking` |

`Masking` is the last net, not the rule: it knows what a phone number looks like, but no name of a person. So do not write values of customers into log messages; write the id.

`NoPersonalDataInLogsIT` calls every endpoint of a service with such values and a random marker in each place, and looks for them in all lines and all spans.

## Metrics

Metrics go to Prometheus every 30 seconds. Labels never hold an id of a customer, a session or an operator. Those of Chargeline itself begin with `cl_`; the ones for messages are explained in [events.md](events.md).

| Metric of commerce | Says |
|---|---|
| `cl_subscriptions` | lines per `state`, over all operators |
| `cl_numbers` | phone numbers per `state`, over all operators |
| `cl_numbers_available_least` | free numbers of the operator that has the fewest |
| `cl_orders_total` | orders that were sent or released, per `state`. Orders that only suspend or resume a line are not counted |
| `cl_order_submit_seconds` | how long sending an order takes, with all its checks |
| `cl_tasks_seconds` | how long the tasks of orders take, per `kind`, from their start to their end |
| `cl_order_cycle_seconds` | how long an order takes from sending to its end |
| `cl_fallout_opened_total` | orders that got stuck, per `code` |
| `cl_fallout_open` | orders that are stuck now, per `code`, over all operators |
| `cl_fallout_overdue` | those of them whose time is over |

| Metric of charging | Says |
|---|---|
| `cl_bucket_faults` | measured once an hour over all operators: `balances` that do not add up, and `unchecked_operators` whose check did not finish |
| `cl_bucket_lock_wait_seconds` | how long a change waits for the lock of its account |
| `cl_nchf_seconds` | how long the calls of the network take, with everything around them, per `operation` and `result` (the HTTP status) |
| `cl_grants_total` | quotas that were granted, per rating `group` |
| `cl_nchf_replay_total` | calls that came again and got their first answer |
| `cl_nchf_anomaly_total` | what was unusual about calls, per `kind` |
| `cl_record_rating_seconds` | how long pricing the records of one account takes, up to 50 at a time |
| `cl_usage_freshness_seconds` | time from the arrival of a record to its price. The goal is 5 minutes for 99 of 100 |
| `cl_late_usage_total` | charges that came after the cut-off of their period |
| `cl_marker_wait_seconds` | how long the oldest cut-off marker has been waiting to be sent, 0 when none is |
| `cl_unfunded_units_total` | usage that nobody pays for, in bytes, seconds or messages, per `reason` |
| `cl_unfunded_value_day` | what it was worth at list price within 24 hours, for the operator with the most |
| `cl_thresholds_total` | marks of balances that were crossed, per `kind` |
| `cl_caps_lifted_total` | caps that were lifted |
| `cl_renewals_total` | periods that began, per `result`: `OPEN`, or `UNPAID` when the wallet had too little |
| `cl_med_records_total` | records of usage, per `result`: `ACCEPTED`, `DUPLICATE` or `SUSPENDED`. A record that is repaired counts again with its new result |
| `cl_med_file_age_seconds` | time since the last file, per `source` |
| `cl_med_source_silence_ratio` | the same, divided by the time that is expected between two files |
| `cl_med_gap_age_seconds` | how long the oldest missing file of a `source` has been missing, 0 when none is |
| `cl_med_file_suspended_ratio` | the largest share of records in suspense in a file of the last 24 hours, per `source` |
| `cl_suspense_open` | records in suspense, per `reason`, over all operators |

The span of a call from the network has the id of the session (`charging.session`) and the rating groups (`charging.groups`), never the subscriber.

## Targets

| What | Target over 30 days | Alert |
|---|---|---|
| Answers to the network | 99.95 of 100 without a status of 500 or more | the rest is used up 14.4 times too fast for 1 hour, or 6 times too fast for 6 hours |
| Time of these answers | 99 of 100 within 100 ms | the same |

## Dashboards and alerts

`scripts/stack.sh up full` starts Grafana on <http://localhost:21017>. The user is `admin`, the password is in `.local/secrets/grafana_admin`. The folder "Chargeline" holds:

| Dashboard | Question |
|---|---|
| Service overview | How many requests, how many fail, how long do they take, which route is slow |
| Messaging | Do changes reach the other services, what stays behind |
| Database pools | Does work wait for a connection |
| Charging | Does the network get its answers in time, what does it get, is anything unusual |

The files are in `deploy/compose/grafana`. Each alert has a label `runbook` with the page that says what to do, and the build fails when that page is missing. Alerts show in Grafana; where they are sent is a decision of each installation.

This Grafana is for a look at the demo: it keeps traces for 24 hours and up to 64 MB of metrics, in memory, and forgets both when the container stops. It loads no plugins from the internet.

## Switches

| Variable | Meaning | Without it |
|---|---|---|
| `TELEMETRY_ENABLED` | send traces and metrics | nothing is sent; trace ids and log lines work all the same |
| `TELEMETRY_ADDRESS` | the collector, OTLP over HTTP | `http://127.0.0.1:21019` |
| `TRACE_ADDRESS` | address of one trace, with `{traceId}` in it | the audit page shows the id without a link |

When the collector is away, spans and metrics are dropped and requests go on as before.

The profile `core` has no collector, so nothing is sent there. The sandbox stands in another network and sends nothing.
