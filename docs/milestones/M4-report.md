# Milestone 4 Report: Events, Out-of-Stock Replacement, Escalation and Notifications

**Date:** 2026-12-15 · **Status:** complete. Build, tests, migrations on the real databases, end-to-end checks through the gateway with the real model, and Kafka checks (topics, consumer lag, dead-letter topics) all pass.

## 1. What was built

| Component | Highlights |
|---|---|
| Kafka foundation (`platform-events`, new shared module) | One **event envelope** for every message (`eventId`, `eventType`, `eventVersion`, `aggregateId`, `correlationId`, `occurredAt`, `payload`). **Transactional outbox**: a service writes its change and the event in one MySQL transaction, and a relay publishes it, so MySQL and Kafka cannot disagree. **Duplicate detection**: consumers record each `eventId` in `processed_events` in the same transaction as their change. **Dead-letter topics**: a failing message is retried 3 times and then copied to `<topic>.DLT`; an unreadable one goes there at once. Message key = order number, so one order's events stay in order. |
| Order service (8082) | Publishes `refund.approval.requested`, `refund.approval.completed`, `order.refunded` (Workflow 1, return or cancellation), `order.status.changed` and `agent.replacement.confirmed` through its outbox. **Order cancellation** (`POST /api/v1/orders/{n}/cancel`): CONFIRMED or PROCESSING only, full automatic refund without the refund limit. **Item replacement** (`POST /api/v1/orders/{n}/items/{sku}/replacement`): swaps one line for a held alternative, absorbs a higher price and refunds a lower one through the payment provider. |
| Inventory service (8083) | **Delay report** (`POST /api/v1/inventory/products/{sku}/delays`, ADMIN): records the delay in `inventory_events` and publishes one `inventory.item.delayed` per affected open order. **Alternatives** (`GET .../products/{sku}/alternatives`): same category, matching key specifications, in stock, price within ±15 % of the price paid (configurable), at most 2. Reservations of type `REPLACEMENT_PROPOSAL` hold stock for an offer. Consumes `order.status.changed`: shipped stock is fulfilled, cancelled stock goes back on the shelf. |
| Agent service (8085) | **Replacement workflow** (BRD FR-3.1 to FR-3.4): consumes `inventory.item.delayed`, checks the order, finds alternatives, **holds their stock**, writes the offer (drafted by the model and checked by code, or a template) and publishes `agent.replacement.proposed`. The order is not changed. New tools `getMyReplacementProposals`, `chooseReplacementOption`, `requestCancellation` and `requestHumanAgent`; choices and cancellations are only **prepared** until the customer confirms. Offers expire after 24 h (holds released, the order keeps the delayed item). Proposals close when the order ships or is cancelled. **Escalation** to a human: a case `ESC-…` and an `agent.escalation.requested` event. Workflow state, audit, executions and tool calls are stored in the new MySQL schema `agent_db`. `GET /api/v1/agent/replacement-proposals` lists the customer's offers. |
| Notification service (8086, new) | Consumes seven topics and writes **notifications**: customers get their refund decisions, refunds, cancellations, replacement offers and confirmed replacements; the **supervisors' inbox** gets refund approval requests and escalations. Channels are separate classes: the in-app inbox (the stored row) and a log channel that never writes the text. Every channel try is recorded in `notification_delivery_attempts`. `GET /api/v1/notifications` and `POST /api/v1/notifications/{id}/read`. |
| API Gateway | Route `/api/v1/notifications/**` to the Notification service (standard rate limit). |
| Frontend | The chat's confirmation card now handles replacements and cancellations (it showed refund wording for every action). New Notifications page for customers and for the supervisors' inbox. |
| Infrastructure and scripts | MySQL schemas and users `agent_db` / `agent_svc` and `notification_db` / `notification_svc`. `scripts/mysql-add-databases.sh` adds them to an existing volume without losing data. `scripts/smoke-test-m4.sh`: Workflow 2, escalation, notifications and Kafka checks end to end. |

### Topics

| Topic | Producer | Consumers |
|---|---|---|
| `inventory.item.delayed` | Inventory | Agent |
| `agent.replacement.proposed` | Agent | Notification |
| `agent.replacement.confirmed` | Order (after the swap) | Agent, Notification |
| `agent.escalation.requested` | Agent | Notification |
| `order.status.changed` | Order | Inventory, Agent, Notification (cancellations) |
| `order.refunded` | Order | Notification |
| `refund.approval.requested` | Order | Notification (supervisors) |
| `refund.approval.completed` | Order | Notification |

`order.status.changed` and `agent.escalation.requested` are not in the BRD's list: they were added so stock follows
shipments and cancellations, open offers close, and supervisors hear about escalations. Every consumed topic has a
`.DLT` topic. Kafka's automatic topic creation stays off; each service declares the topics it uses (3 partitions).

## 2. Verification

| Check | Result |
|---|---|
| `mvn clean verify` (all modules) | **BUILD SUCCESS, 156 tests, 0 failures** (2 skipped: the opt-in retrieval and conversation evaluations). The first full run had one failure in a new Notification test (see "Issues found and fixed"); after the fix the full clean run passed. |
| Flyway on the real databases | `order_db` V5, `inventory_db` V3 and V4, and the new `agent_db` V1 and `notification_db` V1 were applied when the services started; Hibernate `ddl-auto=validate` passes in every service. `agent_db` and `notification_db` were added to the existing volume with `scripts/mysql-add-databases.sh`; earlier data was kept. |
| End-to-end via gateway (`scripts/smoke-test-m4.sh`, real model) | **44/44 passed** on the first run: access rules (401/403), delay report names ORD-1006, the agent's offer appears with both options' stock HELD and **nothing changed on the order**, bob cannot see it, alice is notified; the chat prepares option 1 (`AWAITING_CONFIRMATION`), the order is still unchanged, bob cannot confirm (404), alice's confirmation swaps SKU-HP-001 for SKU-HP-002 and **refunds the 14.00 USD difference**, a second confirmation is refused (404); proposal ACCEPTED, replacement notification, notification ownership; escalation opens a case that only the supervisors' inbox shows; Kafka and database checks (next rows). The re-run path (ORD-1006 already swapped) passes **32/32**. |
| Kafka | All topics exist, **dead-letter topics empty**, **consumer lag 0** for every agent, inventory and notification group, **every outbox event published** in `order_db`, `inventory_db` and `agent_db`. |
| Extra live checks (real model) | Laptop order + delay: the offer was created in about 25 s **with the model's draft accepted** (after the fix below), and alice's notification contained every FR-3.3 part. Cancelling that order: CANCELLED, **1199.00 USD refunded automatically**, the open offer CLOSED, both stock holds RELEASED in Inventory, the order's stock RETURNED, notifications "Order cancelled" and "Refund paid". |
| Earlier milestones | `smoke-test-m1.sh` **20/20**, `smoke-test-m2.sh` **27/27**, `smoke-test-m3.sh` **25/25** (its re-run path) still pass. Run M2 a few seconds after M1: M1's last check uses up the login rate limit on purpose. |
| Correlation id | The delay report's id was followed from Inventory's outbox event to the agent's proposal, its audit row and alice's notification; the confirmation's id from the agent to the Order service's swap and the replacement notification. |
| Audit | `workflow_audit_events`: PROPOSAL_CREATED (options, message source), OPTION_CONFIRMED (adjustment, refund status), PROPOSAL_ACCEPTED, HOLD_RELEASED, PROPOSAL closed on cancellation, ESCALATED, each with actor and correlation id. `agent_executions` / `agent_tool_calls` hold every chat execution. `notification_delivery_attempts`: IN_APP and LOG for every notification. |
| Logs | Scanned every service log of the run: **no JWT, bearer header, sample password or value from `.env`**. The notification log lines carry id, type, reference and recipient only, never the text. |
| Frontend | `npm run lint`, `npm test` (15) and `npm run build` pass after the confirmation-card and Notifications-page changes. |

Tests added in M4 (156 in total, was 94):

* `platform-events` (4, new): envelope and payload reading, messages that are not envelopes are rejected, the
  event's correlation id is in the log context while it is handled, dead-letter topic names.
* `order-service` (43, was 32): events of a cancellation reach a real Kafka broker in order and are marked sent;
  cancellation (refunded once, only by the owner and only before shipping, a refund without an answer stays pending
  and the next request finishes it, a declined refund is FAILED); replacement (a cheaper alternative is refunded, a
  dearer one is paid by the shop, rule refusals, a vanished hold leaves the order unchanged, no shipping or
  cancelling while stock is being taken).
* `inventory-service` (17): new in M4: alternatives match category, key specs, stock and price; a delay report
  updates the restock date and emits one event per unshipped order; a cancelled order returns its stock once even
  when the event arrives twice; a shipped order fulfils its stock; a taken replacement hold follows the order's
  cancellation; topics are created at startup; Kafka: a cancellation event returns stock and an unreadable message
  goes to the dead-letter topic, delay events are published.
* `agent-service` (35, was 10): replacement workflow (18): creation, repeated events, retries re-using holds, refused
  holds, no alternatives, ineligible orders, one open offer per line, draft checks (thousands separators, original
  product, facts block after a model draft), choose and confirm in the chat, another customer's offer, expiry,
  option gone, cancellation and shipment close offers, release failures; chat (15) including escalation on outage,
  unverified policy, customer request, tool limit, cancellation flow and an honest reply when escalation fails;
  Kafka (1): delay event in, proposal event out with the correlation id, poison message to the DLT.
* `notification-service` (15, new): texts per event (7), storage and inbox rules (7): one notification per event even
  when delivered twice, own inbox only, shared supervisor inbox, mark as read, no notification for other status
  changes, broken events leave nothing behind, a failing channel is recorded, the log never contains the text;
  Kafka (1): event in, notification stored, unreadable message to the DLT.
* `api-gateway` (4): the notification route needs a token.

### Issues found and fixed during verification

| Issue | Fix |
|---|---|
| Notification times: the "mark as read" answer showed nanoseconds, the stored value has microseconds, so the same notification showed two different times (one test failed in the first full build) | Times are cut to microseconds before they are stored |
| `scripts/mysql-add-databases.sh` failed in Git Bash: the container path was rewritten into a Windows path | `MSYS_NO_PATHCONV=1` on the `docker compose exec` call |
| Kafka warned that the delay listener's 10-minute poll interval exceeded the connection idle limit (9 minutes) | Poll interval set to 5 minutes (one message takes at most about 2) |
| After a customer asked for a human, the model said an agent "has been connected"; nobody is connected at that point | The tool's description and result now say a case was passed to the support team, who will contact the customer, and forbid claiming a live connection or a time |
| The model's offer drafts left out the option prices, so the check always fell back to the template; a draft that passes the check could also leave out specifications and differences (FR-3.3) | An explicit "write every price exactly as given" instruction, the original product is required, thousands separators are accepted, and code appends a facts block (reason, date, prices, specifications, differences) to every model draft |
| The frontend's confirmation card used refund wording ("A supervisor will need to approve it") for replacements and cancellations | Wording per action type, showing the backend's description |

## 3. Design notes

### 3.1 Replacement workflow (BRD FR-3)

```mermaid
sequenceDiagram
    participant A as Admin
    participant I as Inventory
    participant K as Kafka
    participant G as Agent
    participant O as Order
    participant N as Notification
    participant C as Customer
    A->>I: report delay (SKU, restock date, reason)
    I->>K: inventory.item.delayed (one per open order, via outbox)
    K->>G: delay event
    G->>O: read order (SERVICE token): owner, status, line
    G->>I: alternatives (±15 %, same specs, in stock, max 2)
    G->>I: hold stock for each option (24 h + 15 min)
    G->>G: draft offer (model, checked) or template
    G->>K: agent.replacement.proposed (via outbox)
    K->>N: offer → customer's inbox
    C->>G: chat: "option 1"  → prepared, nothing changed
    C->>G: POST /agent/actions/{id}/confirm
    G->>G: check proposal: own, open, option still held
    G->>O: replace line (held stock, price difference)
    O->>K: agent.replacement.confirmed (includes the price-difference refund)
    G->>I: release the other holds
    K->>N: confirmation → customer's inbox
```

* **No duplicate proposals or order changes.** The proposal id is derived from delay + order + item, the table has a
  unique key on (delay, order, item) and a generated column that allows only one open proposal per order line, and
  the "processed" mark is written in the same transaction as the proposal. A repeated event, or a retry after a
  crash, re-uses the stock holds by their references. The Order service allows one replacement per order line (unique key); repeating the same proposal's request returns the earlier swap.
* **The model never decides.** It drafts the text and picks tools. Which items qualify, the price rules, whether the
  offer is still open and whether the option is still held are all checked in code. A choice becomes a change only
  through the customer's confirm call (FR-3.4: "never accepted solely because an LLM interpreted a message as
  approval").
* **Draft check.** The model's draft must contain the order number, the original product and every option's name
  and price (thousands separators such as "1,099.00" are accepted), may only contain amounts that exist in the
  proposal (prices, differences, totals), no links, and at most 1200 characters. Otherwise, or after 60 s, a
  template is used. Code then always appends a facts block (reason, expected date, each option's price, key
  specifications and differences) and the confirmation instructions, so every offer has all FR-3.3 parts whoever
  wrote the friendly part. In the end-to-end runs the model's first drafts left out the option prices and were
  rejected; with an explicit "write every price exactly as given" instruction the draft was accepted (about 25 s on
  this CPU with the model loaded). When the model is still loading, the 60 s limit is reached and the template is
  used.
* **No alternatives** still tells the customer about the delay (`DELAY_NOTICE`), without options.
* **Expiry.** A job closes offers after 24 h and releases their holds; the order keeps the delayed item. Shipping or
  cancelling the order closes its open offers too.

### 3.2 Escalation (NFR-1)

The agent opens a case when the model or a needed service is unavailable, when a policy cannot be verified, when it
reaches the tool limit, or when the customer asks for a human. The reply then uses the NFR-1 sentence "I cannot verify
this right now; escalating to a human agent." with the case number. If opening the case fails, the reply says so
honestly instead of claiming an escalation. One open case per conversation is reused for an hour.

### 3.3 Notifications

One listener per topic, each in its own consumer group. Each builds the text from the event, saves the notification
and marks the event processed in one transaction. Customer-written text (a refund reason, the last chat message) is
shown to staff in quotes as the customer's own words. The log channel writes only id, type, reference and recipient.
An event that cannot become a notification (for example without a customer id) goes to the dead-letter topic at once.

### 3.4 Data model

| Schema | New tables |
|---|---|
| `order_db` (`V5`) | `outbox_events`, `order_cancellations`, `order_item_replacements` (each with a unique idempotency key) |
| `inventory_db` (`V3`, `V4`) | `inventory_events`, `outbox_events`, `processed_events`, order link on reservations |
| `agent_db` (`V1`, new) | `replacement_proposals`, `replacement_options`, `escalations`, `workflow_audit_events`, `agent_executions`, `agent_tool_calls`, `outbox_events`, `processed_events` |
| `notification_db` (`V1`, new) | `notifications`, `notification_delivery_attempts`, `processed_events` |

### 3.5 Audit (NFR-6)

`workflow_audit_events` records proposals, ignored delays, option choices, confirmations, replacements, expiries,
cancellations and escalations with actor, agent execution id and correlation id. `agent_executions` and
`agent_tool_calls` store every chat execution and tool call (in M3 they were only logged). Refund steps remain in
`refund_audit_events` (Order service).

### 3.6 Security

* Event-driven work has no customer token: the agent uses a SERVICE token (client `agent-orchestrator`, secret from
  `AGENT_SERVICE_CLIENT_SECRET`) only for the order lookup, alternatives and stock holds. Customer actions still use
  the customer's own token.
* The proposal's customer comes from the order, and the event's customer id must match it.
* A customer sees and confirms only their own offers and actions; another customer's look missing (404).
* Notifications: the inbox is chosen from the token (customer id, or the SUPERVISOR inbox for supervisors and
  admins), never from the request. SERVICE tokens get 403.
* Logs carry ids, never tokens, passwords, message texts or chat content.

## 4. Known gaps, deliberately deferred

| Gap | Planned in |
|---|---|
| A customer cannot decline an offer explicitly; it expires after 24 h | later (needs a business decision) |
| No notification when an offer expires | later |
| Delay events are handled one at a time, each waiting up to 60 s for the model's draft | M5 (more partitions and listener threads) |
| Email channel not built: the BRD asks for "log adapter or configurable email". A real email channel would also need its own retry outside the database transaction | when an email provider is chosen |
| Prepared actions saved before M4 under the Redis prefix `agent:pending-refund:` are not read any more (they expire within 30 minutes) | n/a |
| Resilience4j, tracing, metrics, prompt-injection and failure-scenario tests, stale-order cleanup | M5 |

## 5. Upgrade note

On a MySQL volume created before M4, add `AGENT_DB_PASSWORD` and `NOTIFICATION_DB_PASSWORD` to `.env` (see
`.env.example`) and run `bash scripts/mysql-add-databases.sh` once. It re-creates the mysql container with the new
variables and creates the two schemas and users; existing data is kept. Flyway applies the new migrations when each
service starts. Start the new Notification service (`mvn -pl notification-service spring-boot:run`).

## 6. Next: Milestone 5 (hardening)

Resilience4j around the model and the services, tracing and token/latency metrics, prompt-injection and
failure-scenario tests, an idempotency audit, and stale-order cleanup. Not started.
