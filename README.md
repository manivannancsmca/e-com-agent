# Autonomous E-Commerce Operations Agent

An AI-assisted e-commerce operations platform built as Spring Boot microservices. An agent (Spring AI + a local
Ollama model) handles customer requests such as order questions, refunds and cancellations, and offers
alternatives when an ordered item is delayed. Services exchange events over Kafka. Every business decision
(ownership, refund eligibility, approval limits, stock, payments) is enforced by deterministic backend code, never
by the LLM.

* Documentation (architecture, databases, API, events, workflows, testing): [docs/README.md](docs/README.md)
* Plan and decisions: [docs/00-implementation-plan.md](docs/00-implementation-plan.md)
* Milestone reports: [docs/milestones/](docs/milestones/)

## Status

| Milestone | Scope | Status |
|---|---|---|
| M1 | Infrastructure, User, Gateway, Order & Payment, Inventory & Catalog | **Done** |
| M2 | Policy RAG service (pgvector, Ollama embeddings, retrieval evaluation) | **Done** |
| M3 | Agent orchestrator, refund workflow with supervisor approval | **Done** |
| M4 | Kafka events (outbox, dead-letter topics), cancellation, out-of-stock replacement workflow, escalation, notifications | **Done** |
| M5 | Circuit breakers and retries, payout recovery, stale-order cleanup, idempotent order placement, prompt-injection protection, metrics and tracing | **Done** |
| After M5 | Chat streaming, one Swagger UI on the gateway, per-customer AI chat rate limits, token usage and budgets | **Done** |

## Services

| Service | Port | Database | Swagger UI |
|---|---|---|---|
| API Gateway (single entry point) | 8080 (management: 8091) | Redis (rate limits) | **All services: http://localhost:8080/swagger-ui.html** |
| User Management | 8081 | MySQL `user_db` | http://localhost:8081/swagger-ui.html |
| Order & Payment | 8082 | MySQL `order_db` | http://localhost:8082/swagger-ui.html |
| Inventory & Catalog | 8083 | MySQL `inventory_db` | http://localhost:8083/swagger-ui.html |
| Policy & Knowledge (RAG) | 8084 | PostgreSQL + pgvector `policy_db` (and a copy of the vectors in Qdrant, to learn from) | http://localhost:8084/swagger-ui.html |
| Agent Orchestrator (AI chat, workflows) | 8085 | Redis (conversation memory), MySQL `agent_db` | http://localhost:8085/swagger-ui.html |
| Notification | 8086 | MySQL `notification_db` | http://localhost:8086/swagger-ui.html |

The Inventory & Catalog service is also an **MCP server** (`product-catalog`, read-only) at
`/api/v1/inventory/mcp`: MCP clients such as the MCP Inspector, an IDE or Claude Code can search and look up
products. Through the gateway they need a token. See [docs/13-mcp-server.md](docs/13-mcp-server.md).

The gateway's Swagger UI shows every service's API in one place: choose the service in "Select a definition" at the
top right. "Try it out" sends the calls through the gateway (token check, rate limits). To call a protected endpoint,
run `POST /api/v1/auth/login` in User Management, press **Authorize** and paste the `accessToken`; the token is kept
when you switch services.

Infrastructure (Docker Compose): MySQL 8.4 on **3307** (3306 is often taken by a local MySQL), PostgreSQL 17 +
pgvector on 5432, Redis 7.4 on 6379, Kafka 4.4 (KRaft) on 9092, Kafka UI on http://localhost:8090, and Ollama
(local AI models, CPU) on 127.0.0.1:11434 with the embedding model `nomic-embed-text:v1.5`. Optional: the vector
database Qdrant on 6333, open to the local network (dashboard: http://localhost:6333/dashboard), and 127.0.0.1:6334, see
[docs/12-qdrant.md](docs/12-qdrant.md).

## Prerequisites

* Java 25, Maven 3.9+
* Docker Desktop (or Docker Engine) with Compose v2, about 6 GB free disk for images (Ollama alone is ~3.3 GB plus
  a 274 MB model, downloaded on the first `docker compose up`)
* bash and curl, only for the scripts (Git Bash works on Windows)

## Run locally

```bash
# 1. Local secrets (first time only). .env is git-ignored; Compose AND the services read it.
cp .env.example .env

# 2. Infrastructure
docker compose up -d
docker compose ps            # wait until mysql, postgres, redis, kafka and ollama are "healthy"
                             # and ollama-pull-models has exited (it downloads the embedding model once)

# 3. Build everything and run all tests (Testcontainers starts its own databases for the tests)
mvn clean verify

# 4. Start the services, one terminal each (any order)
mvn -pl user-service spring-boot:run
mvn -pl inventory-service spring-boot:run
mvn -pl order-service spring-boot:run
mvn -pl policy-service spring-boot:run
mvn -pl agent-service spring-boot:run
mvn -pl notification-service spring-boot:run
mvn -pl api-gateway spring-boot:run

# 5. Upload the sample policies (once; running it again changes nothing)
bash scripts/ingest-sample-policies.sh

# 6. Check that everything works end to end, through the gateway
bash scripts/smoke-test-m1.sh
bash scripts/smoke-test-m2.sh
bash scripts/smoke-test-m3.sh   # refunds + AI chat; changes sample data (re-runnable), takes a few minutes
bash scripts/smoke-test-m4.sh   # delay -> replacement offer -> confirm, escalation, notifications, Kafka checks
bash scripts/smoke-test-m5.sh   # metrics, Idempotency-Key, prompt injection, circuit breakers, payout recovery

# 7. Web frontend (React): http://localhost:5173. Details in frontend/README.md
cd frontend && cp .env.example .env && npm install && npm run dev

# Optional: measure policy retrieval quality with the real model (about 1 minute, needs step 2)
mvn -pl policy-service test -Dtest=RetrievalEvaluationTest -DretrievalEval=true
#   report: policy-service/target/retrieval-eval/report.md

# Optional: measure how well a chat model handles the customer conversations (CPU: about 22 minutes per model)
mvn -pl agent-service test -Dtest=AgentConversationEvaluationTest -DagentEval=true \
    -Dagent.usage.chat-model=qwen3.5:4b
#   report: agent-service/target/agent-eval/<model>.md

# Optional: all services' logs in one place, Grafana on http://localhost:3000 (details in monitoring/README.md)
cp monitoring/.env.example monitoring/.env      # first time only: set GRAFANA_ADMIN_PASSWORD
docker compose -f monitoring/docker-compose.yml up -d
bash scripts/smoke-test-logging.sh
```

**Coming from Milestone 1?** Postgres now has an admin user and an init script, which only run on an empty volume.
Add `POSTGRES_ADMIN_PASSWORD` to your `.env` (see `.env.example`) and reset once:
`docker compose down -v && docker compose up -d`.

**Coming from Milestone 3?** M4 adds the MySQL schemas `agent_db` and `notification_db`. Add `AGENT_DB_PASSWORD`,
`NOTIFICATION_DB_PASSWORD` and `AGENT_SERVICE_CLIENT_SECRET` to your `.env` (see `.env.example`), then run
`bash scripts/mysql-add-databases.sh` once. It creates them on your existing volume and keeps your data.

**Coming from Milestone 4?** Nothing to do: the new tables and columns (`order_db` V6 and V7, `agent_db` V2) are
created when the services start. Note the gateway's actuator moved to port 8091.

**Adding centralized logging to an existing setup?** Build once (`mvn clean verify`) and restart the services: they
now also write their logs as JSON to `logs/`, which Grafana Alloy sends to Loki. Then start the monitoring stack as
above. Nothing else changes: the console stays readable text.

**Adding Qdrant to an existing setup?** Add `QDRANT_API_KEY` to your `.env` (see `.env.example`), run
`docker compose up -d qdrant` and restart the policy service. Nothing else depends on it.

Each service applies its own Flyway migrations at startup, including the development sample data in
`src/main/resources/db/seed`.

### Monitoring and tracing

* **Logs** (Grafana Loki): every service writes its logs as JSON, Grafana Alloy collects them from Docker containers
  and from `logs/*.json` of services running on this computer, and the Grafana dashboard **Microservices Logs**
  (http://localhost:3000) filters them by service, environment, level and container, shows errors and exceptions with
  their stack traces, and follows one request by its correlation id. The `LoggingAspect` (platform-logging) logs calls
  to the services' business methods, slow calls and exceptions, without logging code in the services. Start, use,
  security and limits: [monitoring/README.md](monitoring/README.md).
* **Metrics** (Prometheus format): `http://localhost:808x/actuator/prometheus` on each service (8081-8086), and
  `http://localhost:8091/actuator/prometheus` for the gateway. The gateway's actuator is on its own management port
  (`GATEWAY_MANAGEMENT_PORT`) so it is never reachable through the public port 8080. Agent metrics: `agent_execution_seconds`
  (latency by status, model and prompt version), `agent_tokens_total`, `agent_tool_call_seconds` and
  `agent_guard_findings_total`; flow control: `agent_model_requests_running`, `agent_model_requests_waiting`,
  `agent_model_wait_seconds`, `agent_chat_busy_total`; circuit breakers: `resilience4j_circuitbreaker_state`. Labels
  never hold customer data.
* **Tracing**: every log line shows `[traceId-spanId]` next to the correlation id; the trace follows a request through
  REST calls and Kafka events. Nothing is sent anywhere by default. To send traces to an OpenTelemetry collector
  (Tempo, Jaeger, ...), set `TRACING_EXPORT_ENABLED=true` and, if needed, `OTEL_EXPORTER_OTLP_TRACES_ENDPOINT`
  (default `http://localhost:4318/v1/traces`). `TRACING_SAMPLING_PROBABILITY` (default `1.0`) sets the share of requests traced.

### Sample accounts (development only)

All passwords are `Password123!`.

| Email | Role | Notes |
|---|---|---|
| alice@example.com | CUSTOMER (id 101) | Owns ORD-1001 … ORD-1006, covering every refund scenario; ORD-1006 (not shipped yet) is used for the delay and replacement workflow |
| bob@example.com | CUSTOMER (id 102) | Owns ORD-2001; used for ownership checks |
| supervisor@example.com | SUPERVISOR | Approves or rejects refunds that need a supervisor; receives escalations |
| admin@example.com | ADMIN | Manages users, catalog, stock and fulfilment; reports delayed items |

### Try it

```bash
TOKEN=$(curl -s -X POST localhost:8080/api/v1/auth/login -H 'Content-Type: application/json' \
  -d '{"email":"alice@example.com","password":"Password123!"}' | sed -E 's/.*"accessToken":"([^"]+)".*/\1/')

curl -s localhost:8080/api/v1/orders/ORD-1001 -H "Authorization: Bearer $TOKEN"
curl -s -X POST localhost:8080/api/v1/orders -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -d '{"items":[{"sku":"SKU-LAP-003","quantity":1}]}'

# Ask the policy knowledge base (after scripts/ingest-sample-policies.sh)
curl -s -X POST localhost:8080/api/v1/policies/search -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -d '{"query":"What is the return policy for electronics?"}'

# Refunds: ask first (changes nothing), then request. The backend decides: paid automatically up to 100 USD,
# otherwise a supervisor approves it (GET/POST /api/v1/refunds/approvals... with the supervisor's token).
curl -s "localhost:8080/api/v1/orders/ORD-1001/refunds/eligibility?sku=SKU-MOU-001" -H "Authorization: Bearer $TOKEN"
curl -s -X POST localhost:8080/api/v1/orders/ORD-1001/refunds -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -d '{"sku":"SKU-MOU-001","reason":"Stopped working"}'

# Chat with the assistant (reuse the sessionId for follow-ups; an answer can take a minute on a CPU).
# A refund the assistant prepares is listed in "pendingActions" and only submitted when you confirm it:
#   POST /api/v1/agent/actions/{actionId}/confirm   (or /cancel)
curl -s -X POST localhost:8080/api/v1/agent/chat -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -d '{"sessionId":"my-first-chat","message":"Can I return the mouse from ORD-1001?"}'
# The same answer as server-sent events: progress while the assistant works, then the checked answer.
curl -s -N -X POST localhost:8080/api/v1/agent/chat -H "Authorization: Bearer $TOKEN" -H 'Accept: text/event-stream' \
  -H 'Content-Type: application/json' -d '{"sessionId":"my-first-chat","message":"And when was it delivered?"}'
# Your AI assistant usage and limits (requests, tokens, cost; today and this month)
curl -s localhost:8080/api/v1/agent/usage/me -H "Authorization: Bearer $TOKEN"

# Out-of-stock replacement (Workflow 2). An admin reports a delay; the agent receives the Kafka event, holds stock
# for up to 2 alternatives and sends alice an offer (valid 24 h). Nothing changes on the order until she chooses
# an option in the chat and confirms it.
ADMIN=$(curl -s -X POST localhost:8080/api/v1/auth/login -H 'Content-Type: application/json' \
  -d '{"email":"admin@example.com","password":"Password123!"}' | sed -E 's/.*"accessToken":"([^"]+)".*/\1/')
curl -s -X POST localhost:8080/api/v1/inventory/products/SKU-HP-001/delays -H "Authorization: Bearer $ADMIN" \
  -H 'Content-Type: application/json' -d '{"expectedRestockDate":"2030-01-10","reason":"Supplier delay"}'
curl -s localhost:8080/api/v1/agent/replacement-proposals -H "Authorization: Bearer $TOKEN"   # after up to a minute
curl -s localhost:8080/api/v1/notifications -H "Authorization: Bearer $TOKEN"
```

### Reset the data

Sample order dates are relative to when the database was created, so refund windows drift over time.
To start fresh: `docker compose down -v && docker compose up -d`, then restart the services.

## Project layout

```text
pom.xml                 parent POM: versions of Spring Boot, Spring Cloud, Spring AI
platform-logging/       shared logging for every service: JSON logs for Grafana Loki, LoggingAspect (Spring AOP)
platform-common/        shared library for servlet services: error format, correlation ids, JWT roles, service tokens
user-service/           registration, login, RS256 JWT issuing + JWKS, profiles, roles
api-gateway/            routing, JWT check, Redis rate limiting, correlation ids (reactive)
order-service/          orders, payments via PaymentProvider (MockPaymentProvider in dev), order status
inventory-service/      catalog, specifications, stock levels, all-or-nothing stock reservations; MCP server (read-only catalog)
policy-service/         policy upload (PDF, Markdown), chunking, embeddings, pgvector search, versions; Qdrant example
platform-events/        shared Kafka code: event envelope, topics, transactional outbox, duplicate detection, dead-letter topics
agent-service/          AI chat: Spring AI ChatClient + Ollama, Redis memory, tools bound to the customer's token;
                        replacement proposals for delayed items, escalations to a human
notification-service/   notifications from Kafka events: customer inboxes and the supervisors' inbox (in-app + log)
frontend/               web app: React + Vite + Tailwind (JavaScript), calls the gateway; see frontend/README.md
docker-compose.yml      MySQL, Postgres+pgvector, Qdrant, Redis, Kafka, Kafka UI, Ollama
docker/mysql/init/      creates one schema + one restricted user per service
docker/postgres/init/   creates policy_db, its owner policy_svc (not a superuser) and the vector extension
docker/spring-service/  Dockerfile that builds and runs any service, with JSON logs on the console
monitoring/             centralized logging: Grafana Loki, Alloy and Grafana (own docker-compose.yml); see monitoring/README.md
kubernetes/             local Kubernetes (Kind) deployment: manifests, overlays, PowerShell scripts; see kubernetes/README.md
sample-data/policies/   sample company policies + manifest.csv (metadata used by the ingest script)
scripts/                smoke tests (also of the logging pipeline), sample-policy upload
docs/                   documentation package (start at docs/README.md), plan, milestone reports
```

## Conventions

* **Errors** are RFC 9457 problem details with a stable `code` and the `correlationId`, e.g.
  `{"status":409,"code":"INSUFFICIENT_STOCK","detail":"...","correlationId":"..."}`.
* **Identity** always comes from the validated JWT. Request bodies never carry a trusted user id.
* **Customers only see their own data.** Another customer's order looks exactly like a missing one (404).
* **Every service validates tokens itself** (issuer, audience, signature via JWKS), not only the gateway.
* **Repeating an order is safe with an `Idempotency-Key`.** `POST /api/v1/orders` accepts an optional header
  `Idempotency-Key` (8-100 chars `[A-Za-z0-9_-:.]`, for example a UUID). The same key with the same cart returns the
  first order again (`Idempotent-Replayed: true`) instead of charging twice; the same key with another cart is refused
  (422 `IDEMPOTENCY_KEY_REUSED`). The web app sends one.
* **A slow or failing service does not take others down.** Calls between services have timeouts, circuit breakers
  (Resilience4j) and one retry where repeating the call is safe. Payment calls are never retried blindly: a refund
  whose payout got no answer is finished by the payout recovery job with the same idempotency key.
* **An interrupted order placement is undone.** An order still `CREATED` 15 minutes after it was created (the service
  stopped mid-way, or the payment provider did not answer) is cancelled automatically: its stock goes back and any
  charge is refunded. A payment provider error answers 503 `PAYMENT_OUTCOME_UNKNOWN`, never "declined".
* **Correlation ids**: send `X-Correlation-Id` (8–64 chars `[A-Za-z0-9._:-]`) or the gateway creates one. It
  appears in every service's log lines for that request.
* **Money** is `DECIMAL(12,2)` / `BigDecimal` with an explicit ISO currency. Amounts in different currencies are
  never added together.
* **No secrets in code or logs.** Secrets live in `.env` locally, and in a secrets manager elsewhere.
* **Policy text is data, not instructions.** Search results carry their source (document, version, section, page)
  and a notice saying so. Business decisions are made by backend rules, never by retrieved text or the LLM.
* **The chat can be streamed.** `POST /api/v1/agent/chat` with `Accept: text/event-stream` sends `progress` events
  ("Looking up the order") while the assistant works, then the answer in one `reply` event, after the reply guard
  checked it. JSON stays the default. Details: [docs/03-rest-api.md](docs/03-rest-api.md).
* **Every chat message passes the customer's AI limits first.** Requests per minute and hour, daily and monthly
  requests, tokens and cost, checked before the model is called, the same on every instance. The real tokens and
  their cost are recorded per message (`ai_usage_records`). Administrators change a customer's limits with
  `PUT /api/v1/agent/usage/budgets/{customerId}`. Details: [docs/10-ai-usage-budgets.md](docs/10-ai-usage-budgets.md).
* **A busy assistant says so at once.** Only a few messages use the model at the same time (one on a CPU) and a few
  more may wait; the next one gets 503 `ASSISTANT_BUSY` ("please send your message again in a minute") instead of
  waiting minutes for a timeout. A busy assistant opens no case for the supervisors, and model calls that timed out
  are not repeated. Settings `AGENT_MODEL_MAX_*`. Details: [docs/05-agent-workflow.md](docs/05-agent-workflow.md#when-the-assistant-is-busy).
* **The same model on a GPU server for many customers.** `AGENT_CHAT_PROVIDER=openai` makes the agent use a model
  server with the OpenAI chat API, such as vLLM on an NVIDIA GPU (`docker compose --profile gpu up -d vllm`), instead
  of Ollama; the model name, prompt, tools and budgets stay the same. Two k6 load tests (`scripts/load-test/`) measure
  the chat end to end and the model server alone: this CPU answers about 2 messages per minute. Details:
  [docs/11-model-serving-and-load-tests.md](docs/11-model-serving-and-load-tests.md).
* **The agent acts as the customer, never more.** Its tools call the services with the customer's own token and take
  no user id. It can prepare a refund request, but only the customer's confirm call submits it.
* **Text that tries to instruct the assistant stays data.** Policy excerpts and product texts that contain
  instruction-like text ("ignore previous instructions", "you are now ...", chat markup) are withheld from the model.
  Such customer messages are answered normally under the same rules, logged and counted (`guard_findings` in
  `agent_executions`). A reply that claims a refund, cancellation or replacement was done when nothing was done is
  replaced before the customer sees it.
* **Money moves only after confirmation.** A refund is REFUNDED only after the payment provider confirmed it, and
  every refund step is in the audit table `refund_audit_events` (who, which channel, which agent execution).
* **Events go through the outbox.** A service writes its change and the event in one MySQL transaction; a relay
  publishes the event to Kafka. Consumers skip events they already handled (`processed_events`) and move messages
  that keep failing to `<topic>.DLT`. Every event carries `eventId`, `eventType`, `eventVersion`, `aggregateId`,
  `correlationId`, `occurredAt` and `payload`.
