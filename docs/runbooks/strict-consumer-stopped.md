# A strict reader has stopped

## What people see

- The metric `cl_dead_letters{strict="true"}` is above 0. It is the number of stopped partitions of the `consumer`.
- `cl_consumer_lag` of the same consumer grows.
- The log of the service says that the reader stopped, with topic, partition, offset and event id.
- A bill run that depends on the reader does not pass its completeness check. It waits; it does not bill too little.

## Why it stops

Most readers put an event they cannot handle aside and go on. A strict reader must not: an event left out would be a charge nobody bills. It stops the partition of that event and tries again each minute. The other partitions go on.

## Check

```
scripts/stack.sh logs billing
docker exec chargeline-bss-kafka-1 /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server 127.0.0.1:9092 --topic <topic> --partition <partition> --offset <offset> --max-messages 1
```

| Reason in the log | Meaning |
|---|---|
| a problem of the database | nothing is wrong with the event; it goes on by itself when the database is back |
| the operator is unknown | the operator is missing in the database of this service: run `scripts/tenant.sh create` again, it leaves what exists |
| the event cannot be read | the sender broke the contract |
| any other | a fault in the reader |

## Repair

1. Repair the cause: the missing data, or the reader with a new version of the service.
2. Do nothing else. Within a minute the reader tries the same event again and goes on from there, in order.

**Never move the offset by hand.** The event would be lost without a trace. If the event itself is wrong, its sender must send a correction, and the reader must learn to leave the wrong one out by its id. That is a change of the code with a test, and it stays in the history.

## Afterwards

The metric is 0, the lag falls, and the completeness check of the bill run passes.
