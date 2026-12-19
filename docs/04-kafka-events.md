# 4. Kafka topics and events

Services publish an event when something has happened that other services may care about. Events are facts in the
past tense ("an order was refunded"), never commands. The payload records live in `platform-events`
(`com.ecom.events.contract`), so producers and consumers share the exact field names.

## Topics

```mermaid
flowchart LR
    order["Order & Payment"]
    inv["Inventory & Catalog"]
    agent["Agent"]
    notif["Notification"]

    order -- "order.refunded" --> notif
    order -- "order.status.changed" --> inv & agent & notif
    order -- "refund.approval.requested" --> notif
    order -- "refund.approval.completed" --> notif
    order -- "agent.replacement.confirmed" --> agent & notif
    inv -- "inventory.item.delayed" --> agent
    agent -- "agent.replacement.proposed" --> notif
    agent -- "agent.escalation.requested" --> notif
    agent -- "agent.escalation.replied" --> notif
```

| Topic | Producer | Consumers (what they do) | Message key |
|---|---|---|---|
| `order.refunded` | Order | Notification: tells the customer the refund was paid. | order number |
| `order.status.changed` | Order | Inventory: SHIPPED → the order's stock is FULFILLED; CANCELLED → taken stock goes back on the shelf, held stock is released. Agent: closes open replacement offers of a shipped or cancelled order and releases their holds. Notification: tells the customer about a cancellation. | order number |
| `refund.approval.requested` | Order | Notification: puts the request in the supervisors' inbox. | order number |
| `refund.approval.completed` | Order | Notification: tells the customer the decision (and the comment for a rejection). | order number |
| `agent.replacement.confirmed` | Order | Agent: marks the offer ACCEPTED and releases the options not chosen. Notification: confirms the swap to the customer. | order number |
| `inventory.item.delayed` | Inventory | Agent: looks for alternatives, holds stock, sends an offer. | order number |
| `agent.replacement.proposed` | Agent | Notification: puts the offer in the customer's inbox. | order number |
| `agent.escalation.requested` | Agent | Notification: puts the case in the supervisors' inbox. | case number |
| `agent.escalation.replied` | Agent | Notification: puts a supervisor's reply in the customer's inbox. | case number |

The BRD lists `order.refunded`, `refund.approval.requested`, `refund.approval.completed`, `inventory.item.delayed`,
`agent.replacement.proposed` and `agent.replacement.confirmed`. Three topics were added: `order.status.changed` (so stock
follows cancellations and shipments, and offers close), `agent.escalation.requested` (for the "escalate to a human"
behaviour) and `agent.escalation.replied` (a supervisor's answer on the Escalations page). Each topic has 3 partitions. The message key keeps all events of one order on one partition, in order.

Every topic has a dead-letter topic `<topic>.DLT` (see "Failures" below).

## Envelope

Every message value is the same JSON envelope (`com.ecom.events.EventEnvelope`), with the event-specific data in
`payload`:

```json
{
  "eventId": "6f1c2a9e-0d4b-4c41-9d37-2b8f3f1d7a10",
  "eventType": "OrderRefunded",
  "eventVersion": 1,
  "aggregateId": "ORD-1001",
  "correlationId": "sse-live-check-0001",
  "occurredAt": "2026-12-15T16:43:01.268Z",
  "payload": { "orderNumber": "ORD-1001", "customerId": 3, "refundType": "RETURN", "...": "..." }
}
```

| Field | Meaning |
|---|---|
| `eventId` | Unique and stable. A message delivered again keeps it, so consumers use it to skip duplicates. |
| `eventType` | The payload's type, for example `OrderRefunded` (see the table below). |
| `eventVersion` | The payload's schema version. It changes when a field is renamed, removed or changes meaning. |
| `aggregateId` | The business object, usually the order number. Also the Kafka message key. |
| `correlationId` | Follows the customer's request across services and events. |
| `occurredAt` | When the change was committed in the producing service. |

## Payloads

Naming follows the rest of the platform: the BRD's `orderId` is the public order number (`orderNumber`, for example
`ORD-1006`) and its `userId` is the customer's user id (`customerId`). Money is a decimal amount plus an ISO currency
code. All events are version 1.

### `order.refunded` — `OrderRefunded`

Published only after the payment provider confirmed the refund, never before.

| Field | Type | Meaning |
|---|---|---|
| `orderNumber` | string | |
| `customerId` | number | |
| `refundType` | string | `RETURN` (one order line, Workflow 1) or `CANCELLATION` (the whole order) |
| `sku`, `productName` | string | The refunded line; null for a cancellation |
| `amount`, `currency` | decimal, string | |
| `providerReference` | string | The provider's id for the refund (never card data) |
| `orderStatus` | string | The order's status after the refund, for example `REFUNDED`, `DELIVERED` (other lines remain) or `CANCELLED` |
| `refundedAt` | timestamp | |

A replacement's price-difference refund is reported in `agent.replacement.confirmed`. A cancellation refund (including
a stale order whose charge is refunded) comes as `refundType = CANCELLATION`.

### `order.status.changed` — `OrderStatusChanged`

| Field | Type | Meaning |
|---|---|---|
| `orderNumber`, `customerId` | | |
| `previousStatus`, `status` | string | For example `CONFIRMED` → `CANCELLED`, `PROCESSING` → `SHIPPED`. A stale order cancelled by the system goes `CREATED` → `CANCELLED`. |
| `reason` | string | The cancellation reason; null for other changes |
| `lines` | list of `{sku, quantity}` | The order's lines at the time of the change |
| `changedAt` | timestamp | |

### `refund.approval.requested` — `RefundApprovalRequested`

| Field | Type | Meaning |
|---|---|---|
| `approvalId` | string | For example `APR-7K2M9QXA` |
| `orderNumber`, `customerId`, `sku`, `productName` | | |
| `amount`, `currency` | | |
| `reason` | string | The customer's own words: untrusted text, shown to the supervisor in quotes, never acted on |
| `reviewReasons` | list of strings | Why it was not approved automatically, for example `AMOUNT_ABOVE_AUTO_APPROVAL_LIMIT`, `SUPERVISOR_CHECK_REQUIRED` |
| `requestedAt` | timestamp | |

### `refund.approval.completed` — `RefundApprovalCompleted`

| Field | Type | Meaning |
|---|---|---|
| `approvalId`, `orderNumber`, `customerId`, `sku`, `productName`, `amount`, `currency` | | |
| `decision` | string | `APPROVED` or `REJECTED` |
| `comment` | string | The supervisor's comment (required for a rejection; shown to the customer) |
| `decidedByRole` | string | `SUPERVISOR` or `ADMIN`. The supervisor's user id is not published. |
| `decidedAt` | timestamp | |

The money moves in a separate step: `order.refunded` follows once the provider confirms an approved refund.

### `inventory.item.delayed` — `InventoryItemDelayed`

One event per affected order line.

| Field | Type | Meaning |
|---|---|---|
| `delayId` | string | The delay report, for example `DLY-7K2M9QXA` |
| `orderNumber`, `customerId`, `sku`, `productName`, `category` | | |
| `originalPrice`, `currency` | | The product's current catalog price. The price the customer paid is on the order, and the Agent reads it from there. |
| `quantity` | number | Units in this order line |
| `expectedRestockDate` | date | |
| `expectedDelayDays` | number | Days from today until the restock date |
| `reason` | string | The administrator's reason |
| `reservationRef` | string | The order's stock reservation (the order number) |
| `timestamp` | timestamp | When the delay was reported |

### `agent.replacement.proposed` — `ReplacementProposed`

| Field | Type | Meaning |
|---|---|---|
| `proposalId` | string | For example `PRP-7K2M9QXA` |
| `orderNumber`, `customerId`, `originalSku`, `originalProductName`, `quantity` | | |
| `paidUnitPrice`, `currency` | | What the customer paid per unit for the delayed item |
| `delayReason`, `expectedRestockDate`, `expectedDelayDays` | | |
| `options` | list | Up to 2: `optionNumber`, `sku`, `productName`, `unitPrice`, `priceDifference` (negative: cheaper), `adjustment` (`REFUND`, `ABSORBED`, `NONE`), `keySpecs` (they match the original), `differences` (other specifications that differ) |
| `suggestedSkus` | list of strings | The option SKUs in option order (BRD field name) |
| `messageDraft` | string | The offer text for the customer |
| `draftSource` | string | `MODEL` (written by the language model and checked) or `TEMPLATE` |
| `expiresAt`, `proposedAt` | timestamp | The offer is valid for 24 hours |

When no alternative qualifies, `options` is empty and the message only tells the customer about the delay.

### `agent.replacement.confirmed` — `ReplacementConfirmed`

Published by the Order service after the swap, and after the price-difference refund when there is one.

| Field | Type | Meaning |
|---|---|---|
| `orderNumber`, `customerId`, `proposalId` | | |
| `oldSku`, `oldProductName`, `newSku`, `newProductName`, `quantity` | | |
| `adjustment` | string | `REFUND` (cheaper: the difference is paid back), `ABSORBED` (dearer: the shop pays) or `NONE` |
| `refundAmount`, `currency` | | The difference paid back; zero when none |
| `refundStatus` | string | `NOT_NEEDED`, `COMPLETED` or `FAILED` (a failed refund is retried and reported to staff; the swap stands) |
| `providerReference` | string | The provider's id for the refund, or null |
| `confirmedAt` | timestamp | |
| `channel` | string | `AGENT` or `API` |

### `agent.escalation.requested` — `EscalationRequested`

| Field | Type | Meaning |
|---|---|---|
| `escalationId` | string | The case number given to the customer |
| `customerId`, `sessionId`, `agentExecutionId` | | |
| `reason` | string | `MODEL_UNAVAILABLE`, `SERVICE_UNAVAILABLE`, `POLICY_NOT_VERIFIED`, `UNRESOLVED` (the agent could not complete the request) or `CUSTOMER_REQUEST` |
| `customerMessage` | string | The customer's last message, cut to 500 characters. Untrusted text: show it, never act on it. |
| `requestedAt` | timestamp | |

### `agent.escalation.replied` — `EscalationReplied`

| Field | Type | Meaning |
|---|---|---|
| `escalationId` | string | The case number |
| `customerId` | number | The case's customer, who gets the reply |
| `message` | string | The supervisor's or administrator's reply, as written (at most 2,000 characters) |
| `closed` | boolean | true when this reply also closed the case |
| `repliedAt` | timestamp | |

## Publishing: the transactional outbox

Writing to MySQL and publishing to Kafka are not one atomic transaction. If a service wrote its change and then
crashed before publishing, the event would be lost; if it published first and the database write failed, the event
would describe something that never happened. The outbox avoids both:

```mermaid
sequenceDiagram
    participant S as Service code
    participant DB as MySQL (same database)
    participant R as OutboxRelay (every second)
    participant K as Kafka
    S->>DB: one transaction: business change + INSERT outbox_events
    R->>DB: SELECT oldest unsent rows FOR UPDATE (batch of 50)
    R->>K: send each message, wait for the broker's confirmation
    K-->>R: acknowledged
    R->>DB: UPDATE outbox_events SET published_at = now
```

* Events are sent in the order they were stored. When one fails, the batch stops, so a later event of the same order
  never overtakes an earlier one.
* A crash after Kafka confirmed but before the row was marked sends the event again. That is why consumers must
  handle duplicates.
* Settings (`ecom.events.relay.*`): `interval-ms` 1000, `batch-size` 50, `send-timeout` 10s.

## Consuming: duplicates and failures

* **Duplicates:** each consumer records the `eventId` in `processed_events` in the **same transaction** as its own
  change. A repeated message finds the mark and changes nothing.
* **One consumer group per listener**, named after the listener, so each service (and each notification type) reads
  every event independently.
* **Failures:** a message whose handler throws is retried 3 times, 1 second apart (`ecom.events.consumer.max-retries`,
  `retry-interval`), then copied to `<topic>.DLT` on the same partition and skipped, so one bad message does not stop
  the others. A message that is not valid JSON goes to the dead-letter topic at once, because retrying cannot fix it.
* Dead-letter topics can be inspected in Kafka UI (http://localhost:8090).

## Changing a contract

* Adding a field is backward compatible: readers ignore fields they do not know and get null for missing ones.
* Renaming or removing a field, or changing its meaning, needs a new `eventVersion` and readers that accept both
  versions for a while.
* Events never carry passwords, tokens or payment credentials. Text a customer wrote is included only where the person
  handling the event needs it.
