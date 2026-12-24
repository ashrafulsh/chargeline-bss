# Messages do not move

## What people see

| Sign | Meaning |
|---|---|
| `cl_outbox_oldest_seconds` over 60 | the relay cannot hand messages to the broker of this `destination` |
| `cl_consumer_lag` grows, the outbox is empty | the reader is slow or stopped |
| `cl_dead_letters` above 0 | single messages were put aside; the rest goes on |
| the page "Dead letters" says the broker does not answer | Kafka or RabbitMQ is away |

Nothing is lost in any of these cases. Changes are stored and their messages wait in `outbox_event`, so people can go on working. What depends on another service is late.

## Check

```
scripts/stack.sh status
scripts/stack.sh logs kafka
scripts/stack.sh logs rabbitmq
scripts/stack.sh logs commerce
docker exec chargeline-bss-postgres-1 psql -U postgres -d commerce -c "select destination, target, count(*), min(created_at) from outbox_event where published_at is null group by 1, 2"
```

The service logs how many rows wait for which broker, each second while it lasts.

## Repair

**A broker is away.** Start it with `scripts/stack.sh up <profile> --no-build`, with the profile that was running (`core` or `full`). The relay finds it again by itself, sends the oldest rows first and declares missing topics and queues.

**The broker runs, but the rows wait.** One instance of the service holds the lock of the relay. If it hangs, restart it; another one takes over within a second.

**A topic was lost.** The relay makes it again, empty. The readers still hold positions of the old topic, and `cl_consumer_lag` counts everything in the new one as unread until each has read on. Stop the service, delete those positions, start it; the readers begin at the start of the topic, and what they handled before has no second effect:

```
docker exec chargeline-bss-kafka-1 /opt/kafka/bin/kafka-consumer-groups.sh --bootstrap-server localhost:9092 --delete-offsets --group commerce.probe --topic commerce.probe.v1
```

**A dead letter.** Open `/console/ops/dead-letters`, read the reason, repair the cause, then "Replay". When the reason is still there the page says so and the message stays. A replay is safe to repeat: a message that was handled has no second effect.

| Reason | Meaning |
|---|---|
| name of an error | the reader failed; the log of the service has the details under the id of the message |
| `delivery_limit` | the job failed as often as its queue allows |
| `rejected` | the job could not be read |

## Afterwards

`cl_outbox_pending` is back to 0, and the page shows "No dead letters".
