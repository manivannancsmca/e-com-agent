# 1. Microservices architecture

The platform is a set of Spring Boot services behind one API gateway. Services talk to each other in two ways:

* **REST calls** when an answer is needed right away (for example, the Order service reserves stock before it takes
  the payment).
* **Kafka events** when something has happened and other services may react later (for example, an order was
  cancelled, so the Inventory service puts its stock back).

Every business decision (who owns an order, whether a refund is allowed, approval limits, stock, payments) is made by
ordinary Java code in the service that owns the data. The language model in the Agent service only chooses which
tools to call and writes the text of its answers.

## Diagram

```mermaid
flowchart LR
    subgraph clients[Clients]
        web["Web app<br/>React + Vite :5173"]
        api["API clients<br/>curl, Swagger UI"]
    end

    gw["API Gateway :8080<br/>JWT check, rate limits,<br/>correlation id, timeouts"]

    subgraph services[Spring Boot services]
        user["User :8081<br/>login, JWT + JWKS,<br/>profiles, roles"]
        order["Order & Payment :8082<br/>orders, payments, refunds,<br/>cancellations, replacements"]
        inv["Inventory & Catalog :8083<br/>products, stock,<br/>reservations, delays"]
        policy["Policy & Knowledge :8084<br/>policy upload, RAG search"]
        agent["Agent :8085<br/>AI chat, tools,<br/>replacement offers, escalations"]
        notif["Notification :8086<br/>customer and<br/>supervisor inboxes"]
    end

    subgraph infra[Infrastructure, Docker Compose]
        mysql[("MySQL 8.4<br/>user_db, order_db, inventory_db,<br/>agent_db, notification_db")]
        pg[("PostgreSQL 17 + pgvector<br/>policy_db")]
        qdrant[("Qdrant 1.20<br/>copy of the policy vectors,<br/>to learn from")]
        redis[("Redis 7.4<br/>rate limits, chat memory,<br/>prepared actions")]
        kafka{{"Kafka 4.4 (KRaft)<br/>8 topics + .DLT"}}
        ollama["Ollama<br/>qwen3.5:4b (chat)<br/>nomic-embed-text (embeddings)"]
    end

    web --> gw
    api --> gw
    gw --> user & order & inv & policy & agent & notif
    gw -. rate limits .-> redis

    agent -- "customer's token" --> order
    agent -- "customer's token" --> policy
    agent -- "catalog, stock holds<br/>(service token)" --> inv
    agent -- "orders for offers<br/>(service token)" --> order
    order -- "reservations<br/>(service token)" --> inv
    order -- "active policy versions<br/>(service token)" --> policy
    agent --> ollama
    policy --> ollama
    agent -.-> redis

    user & order & inv & agent & notif --> mysql
    policy --> pg
    policy -. "admin only" .-> qdrant

    order -- outbox --> kafka
    inv -- outbox --> kafka
    agent -- outbox --> kafka
    kafka --> inv & agent & notif
```

Every service checks every token itself (signature through the User service's JWKS endpoint, issuer and audience),
not only the gateway. The JWKS link is left out of the diagram to keep it readable.

## Services

| Service | Port | Owns | Main responsibilities |
|---|---|---|---|
| API Gateway | 8080, management 8091 | nothing (Redis for rate limits) | Single entry point. Routes `/api/v1/**` to the services, checks the JWT, applies per-user rate limits, creates or accepts the `X-Correlation-Id`, applies timeouts (30 s, the chat 300 s). Blocks internal endpoints (`/api/v1/auth/service-token`, `/api/v1/inventory/reservations/**`). Serves one Swagger UI for all services (`/swagger-ui.html`), with each service's OpenAPI document routed from `/v3/api-docs/<service>`. |
| User Management | 8081 | `user_db` | Registration, login, RS256 JWT access tokens, JWKS endpoint, service tokens for the Order and Agent services (client credentials), profiles, roles. |
| Order & Payment | 8082 | `order_db` | Order placement (stock reservation, payment through `PaymentProvider`), order status, refund rules and refund requests, supervisor approvals, payouts, cancellations, line replacements, idempotent order placement, stale-order cleanup, payout recovery. |
| Inventory & Catalog | 8083 | `inventory_db` | Categories, products, specifications, stock levels, all-or-nothing stock reservations, alternatives for a product, delay reports. |
| Policy & Knowledge | 8084 | `policy_db` (PostgreSQL + pgvector) | Policy upload (PDF, Markdown), chunking, embeddings, versions (DRAFT, ACTIVE, SUPERSEDED, RETIRED), hybrid search with source references. |
| Agent Orchestrator | 8085 | `agent_db`, Redis | Customer chat with Spring AI (JSON or server-sent events), tools bound to the customer's token, prepared actions that the customer confirms, replacement offers for delayed items, escalations to a human (answered by supervisors on the Escalations page), audit of every agent execution, per-customer AI chat rate limits, token budgets and cost ([10](10-ai-usage-budgets.md)). |
| Notification | 8086 | `notification_db` | Turns events into in-app notifications: the customer's inbox (including supervisors' replies to escalated chats), and a shared inbox for supervisors (refund approvals, escalations). Also writes a log line per notification. |

Shared code:

* `platform-common`: error format (RFC 9457 problem details), correlation ids, JWT role mapping, service tokens.
* `platform-events`: the event envelope, topic names, the transactional outbox (writer and relay), duplicate
  detection for consumers, dead-letter handling, and the payload records shared by producers and consumers.

## Requests through the system

**A customer places an order** (`POST /api/v1/orders`):

1. The gateway checks the token and the rate limit, and forwards the request with a correlation id.
2. The Order service checks the `Idempotency-Key` (when sent), reads the current catalog prices, and saves the order
   as CREATED with a PENDING payment.
3. It asks the Inventory service to reserve the stock (all items or none).
4. It charges the payment through `PaymentProvider` (a mock in development) with the key `charge:<order number>`.
5. It confirms the reservation (the stock is taken for good) and marks the order CONFIRMED. If a step after the
   reservation fails, the stock is released and a captured charge is refunded. An order still CREATED after 15
   minutes (the service stopped, or the payment provider never answered) is cancelled by a background job.

**A customer chats with the assistant** (`POST /api/v1/agent/chat`): see
[05-agent-workflow.md](05-agent-workflow.md).

**An administrator reports a delayed product**: see [08-replacement-workflow.md](08-replacement-workflow.md).

## Security model

* **Identity comes from the token only.** The customer id is the JWT subject. No request body carries a trusted user
  id, and the agent's tools take no user id at all.
* **Customers see only their own data.** Another customer's order answers exactly like a missing one (404).
* **Roles:** `CUSTOMER`, `SUPERVISOR`, `ADMIN`, and `SERVICE` for service tokens. Each endpoint's roles are listed in
  [03-rest-api.md](03-rest-api.md).
* **The agent acts as the customer.** Its tools call the services with the customer's own token, so the services
  apply the same checks as for the web app. Only the replacement workflow, which starts from a Kafka event and has
  no customer request, uses the Agent service's service token, and it still checks that the order belongs to the
  customer in the event.
* **Money moves only after a deliberate confirmation.** The agent can prepare a refund, a replacement choice or a
  cancellation; only the customer's confirm call submits it, and the Order service decides again from scratch.
* **Secrets** are read from environment variables (`.env` locally, never committed). Passwords, tokens and payment
  data are never logged.

## Reliability

| Concern | How it is handled | Details |
|---|---|---|
| A slow or failing service | Timeouts on every call, Resilience4j circuit breakers, one retry only where repeating is safe | [M5 report §3.1](milestones/M5-report.md) |
| Database change and event must both happen | Transactional outbox: the event is written in the same MySQL transaction, a relay publishes it | [04-kafka-events.md](04-kafka-events.md) |
| A Kafka message delivered twice | `processed_events` table per consuming service | [04-kafka-events.md](04-kafka-events.md) |
| A payment call with no answer | Never retried blindly; the same idempotency key is used again by the payout recovery job | [07-refund-workflow.md](07-refund-workflow.md) |
| A repeated order request | `Idempotency-Key` header, stored in MySQL (`idempotency_records`), not only in Redis | [M5 report §3.3](milestones/M5-report.md) |
| The model is down or loops | Breaker on the model, tool-call limits, escalation to a human with a case number | [05-agent-workflow.md](05-agent-workflow.md) |
| Redis is down | The chat still answers, without the earlier messages of the conversation | [M5 report](milestones/M5-report.md) |
| One customer uses the model too much | Per-customer rate limits, token and cost budgets, checked before the model is called, consistent across instances (row lock in MySQL) | [10-ai-usage-budgets.md](10-ai-usage-budgets.md) |

## Observability

* Every log line carries the service name, the correlation id and the trace id. All services write their logs as
  JSON (shared module `platform-logging`); Grafana Alloy collects them into Grafana Loki, and Grafana shows them
  in one dashboard. A Spring AOP aspect logs the calls, slow calls and exceptions of the business methods, so the
  business code holds no logging code for them. See [monitoring/README.md](../monitoring/README.md).
* Metrics: `/actuator/prometheus` on each service's port (the gateway's on 8091), including agent executions,
  tokens, tool calls, guard findings and circuit breaker states.
* Tracing: Micrometer Tracing with the OpenTelemetry bridge; export over OTLP is switched on with
  `TRACING_EXPORT_ENABLED=true`.
* Audit tables: `refund_audit_events` (order_db), `inventory_events` (inventory_db), `workflow_audit_events`,
  `agent_executions` and `agent_tool_calls` (agent_db), `policy_document_status_history` (policy_db).
