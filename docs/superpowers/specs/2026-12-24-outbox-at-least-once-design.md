# G1: outbox that does not lose events

Fixes B-41 (relay gave up after 5 attempts, about 15 seconds of broker downtime) and B-42 (a send that did not throw was treated as delivered).

## Failure classes

| What happened | Outcome |
|---|---|
| Broker acked the publish | PROCESSED |
| Broker returned it as unroutable (`mandatory`), type listed in `unrouted-ok-prefixes` | PROCESSED, WARN log. Only `showtime.events.` today: nothing binds them yet. |
| Broker returned it as unroutable, any other type | retry. For `booking.events.*` and `payment.events.*` (bound by ticket, notification and booking) NO_ROUTE means the consumer's queue is missing, for example a fresh broker or a rebuilt vhost where the publisher started first. |
| Send threw a connection error (`AmqpConnectException`, `AmqpIOException`) | retry, and stop sending the rest of the batch: they stay PENDING for the next poll |
| Send threw anything else | retry |
| Broker nacked | retry |
| No confirm within `confirm-timeout-ms` (default 5 s) | retry |
| Payload could not be serialized | FAILED at once; retrying cannot help |

Retries never stop. The delay doubles from `base-backoff-ms` up to `max-backoff-ms` (60 s). From `alert-after-retries` (default 10) onward each failure logs at ERROR so it can be alerted on. `max-retries` is removed.

## Publisher confirms

- The relay sends the whole batch, each message with a `CorrelationData` carrying the event id. It then waits for each confirm against one shared deadline.
- The library adds low-priority defaults `spring.rabbitmq.publisher-confirm-type=correlated`, `spring.rabbitmq.publisher-returns=true` and `spring.rabbitmq.template.mandatory=true` through an `EnvironmentPostProcessor`. Services need no config change but can override them.
- It also defaults `spring.rabbitmq.connection-timeout=5s` (amqp-client waits 60 s). Together with stopping the batch on the first connection error, an unreachable broker holds the batch's row locks for about 5 s, not up to 100 minutes.
- If the template's connection factory does not have confirms enabled, the auto-configuration fails at startup. Without confirms every event would time out and nothing would ever be marked processed.

## Metrics

When Micrometer is present, the gauge `cinetix.outbox.events{status=pending|failed}` exposes the outbox backlog, for the E3 dashboard and alerts. Both counts use partial indexes (`idx_outbox_relay` for PENDING, `idx_outbox_failed` from `V1_2`), since PROCESSED rows are never pruned (pruning is not done yet).

## Delivery guarantee

At-least-once: a crash between the broker ack and the commit of `markProcessed` republishes the event, and consumers already de-duplicate by message id (inbox tables).

## Out of scope

Requeueing events that were marked FAILED before this change:

```sql
UPDATE outbox_events SET status = 'PENDING', retry_after = NULL WHERE status = 'FAILED';
```

## Tests (unit, no broker)

- ack gives PROCESSED; nack, timeout and send exception give a retry, and retry 50 is still not FAILED;
- serialization failure gives FAILED;
- a returned message gives PROCESSED for an allowed prefix and a retry for any other type;
- a connection error stops the batch after one send, and events already sent still get their confirm;
- one slow confirm does not hold up the rest of the batch beyond the deadline;
- the environment defaults apply and can be overridden;
- startup fails without confirms;
- the gauges report the counts.

Only a real RabbitMQ can show confirms end to end; that waits for Docker.
