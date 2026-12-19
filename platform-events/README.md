# platform-events

Shared Kafka code for the services that publish or consume events (Milestone 4). It is a plain library, not a
service.

| Class | Used by | What it does |
|---|---|---|
| `EventEnvelope` | all | The JSON wrapper around every message: `eventId`, `eventType`, `eventVersion`, `aggregateId`, `correlationId`, `occurredAt`, `payload` (BRD section 5). |
| `Topics` | all | Topic names, the `.DLT` naming rule, and `declareAll(...)` to create topics at startup (the broker does not create topics by itself). |
| `contract.*` | all | One record per event payload, shared by producer and consumers. |
| `outbox.OutboxWriter` | producers | Stores an event in the service's `outbox_events` table, inside the same transaction as the business change. |
| `outbox.OutboxRelay` | producers | Sends stored events to Kafka every second, in order, and marks them sent. |
| `consumer.ProcessedEvents` | consumers | Records handled event ids, so a repeated message changes nothing. |
| `consumer.ConsumerConfiguration` | consumers | Retry, then dead-letter topic `<topic>.DLT`, for every `@KafkaListener`. |
| `EventReader` | consumers | Parses an envelope and its payload, and puts the event's correlation id in the log context. |

## Using it

A producer imports `OutboxConfiguration` and calls the writer inside its transaction:

```java
outbox.add(Topics.ORDER_REFUNDED, order.getOrderNumber(), OrderRefunded.TYPE, OrderRefunded.VERSION,
        new OrderRefunded(...));
```

A consumer imports `ConsumerConfiguration` and handles a message like this:

```java
@KafkaListener(topics = Topics.ORDER_STATUS_CHANGED, groupId = "inventory-service")
void onOrderStatusChanged(String message) {
    EventEnvelope event = reader.read(message);
    reader.handle(event, () -> transaction.executeWithoutResult(status -> {
        if (!processed.markProcessed("inventory.order-status", event.eventId())) {
            return; // seen before
        }
        OrderStatusChanged change = reader.payload(event, OrderStatusChanged.class);
        // ... change the database ...
    }));
}
```

## Tables each service creates in its own Flyway migration (MySQL)

```sql
-- Events waiting to be sent to Kafka (producers).
CREATE TABLE outbox_events (
    id           BIGINT       NOT NULL AUTO_INCREMENT,
    event_id     VARCHAR(36)  NOT NULL,
    topic        VARCHAR(100) NOT NULL,
    message_key  VARCHAR(100) NOT NULL,
    event_type   VARCHAR(60)  NOT NULL,
    envelope     TEXT         NOT NULL,
    created_at   TIMESTAMP(6) NOT NULL,
    published_at TIMESTAMP(6),
    attempts     INT          NOT NULL DEFAULT 0,
    last_error   VARCHAR(300),
    CONSTRAINT pk_outbox_events PRIMARY KEY (id),
    CONSTRAINT uk_outbox_events_event UNIQUE (event_id)
);
CREATE INDEX ix_outbox_events_pending ON outbox_events (published_at, id);

-- Events already handled (consumers).
CREATE TABLE processed_events (
    event_id     VARCHAR(36)  NOT NULL,
    consumer     VARCHAR(60)  NOT NULL,
    processed_at TIMESTAMP(6) NOT NULL,
    CONSTRAINT pk_processed_events PRIMARY KEY (event_id, consumer)
);
```

## Settings

```yaml
spring:
  kafka:
    bootstrap-servers: ${KAFKA_BOOTSTRAP_SERVERS:localhost:9092}
ecom:
  events:
    relay:
      enabled: true      # set false in tests without Kafka
      interval-ms: 1000
      batch-size: 50
      send-timeout: 10s
    consumer:
      max-retries: 3
      retry-interval: 1s
```

## Delivery guarantees, in short

- An event is stored if and only if its business change commits.
- It reaches Kafka at least once, and in the order it was stored. A crash can send it twice.
- Consumers make the second delivery harmless with `ProcessedEvents`.
- A message that keeps failing goes to `<topic>.DLT`, so the messages after it are not blocked. Replaying from a
  dead-letter topic is a manual step for now (Milestone 5 adds tooling and alerts).
- Sent rows stay in `outbox_events` (useful for tracing). A clean-up job is planned for Milestone 5.
