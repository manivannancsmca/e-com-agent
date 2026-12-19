# 3. REST API

This page lists every endpoint and who may call it. The full request and response schemas, with examples, are in
the Swagger UI (OpenAPI 3), generated from the code so they cannot drift.

**All services in one place: http://localhost:8080/swagger-ui.html** (on the gateway). Choose the service in "Select
a definition" at the top right. The gateway loads each service's document through its own routes
(`/v3/api-docs/user-service`, `/v3/api-docs/order-service`, and so on), and every document names `/` as its server,
so "Try it out" calls go through the gateway like any client's: with the token check, the rate limits, and the
internal endpoints blocked (they are listed in the documents but answer 403 through the gateway). To call a protected
endpoint, run `POST /api/v1/auth/login` in User Management, copy the `accessToken`, press **Authorize** and paste it.
The browser keeps the token when you switch services or reload the page, until it expires.

Each service also serves its own Swagger UI, which calls that service directly:

| Service | Swagger UI | OpenAPI JSON |
|---|---|---|
| User | http://localhost:8081/swagger-ui.html | http://localhost:8081/v3/api-docs |
| Order & Payment | http://localhost:8082/swagger-ui.html | http://localhost:8082/v3/api-docs |
| Inventory & Catalog | http://localhost:8083/swagger-ui.html | http://localhost:8083/v3/api-docs |
| Policy & Knowledge | http://localhost:8084/swagger-ui.html | http://localhost:8084/v3/api-docs |
| Agent | http://localhost:8085/swagger-ui.html | http://localhost:8085/v3/api-docs |
| Notification | http://localhost:8086/swagger-ui.html | http://localhost:8086/v3/api-docs |

## Conventions

* **Base URL:** clients call the gateway, `http://localhost:8080/api/v1/...`. The service ports are for development
  and Swagger only.
* **Authentication:** `Authorization: Bearer <accessToken>` from `POST /api/v1/auth/login`. Every service checks
  the token itself, not only the gateway.
* **Errors** are RFC 9457 problem details with a stable `code` and the `correlationId`:

  ```json
  {"status": 409, "code": "INSUFFICIENT_STOCK", "detail": "Only 2 left.", "correlationId": "4f9c..."}
  ```

  Validation errors (400 `VALIDATION_FAILED`) add `errors: [{field, message}]`. Use `code` in client logic, never
  the text.
* **Correlation id:** send `X-Correlation-Id` (8-64 characters `[A-Za-z0-9._:-]`) or the gateway creates one. It is
  returned in the response and appears in every log line of the request, in every service.
* **Idempotency:** `POST /api/v1/orders` accepts `Idempotency-Key` (8-100 characters `[A-Za-z0-9_-:.]`). The same key
  with the same cart returns the first order again with `Idempotent-Replayed: true`; with another cart it is refused
  (422 `IDEMPOTENCY_KEY_REUSED`).
* **Rate limits** (gateway, per user or per IP when signed out): sign-in and registration 1 per second with bursts of
  5; the chat 1 per second with bursts of 60 (a ceiling against floods); everything else 20 per second with bursts of
  40. A refused request gets 429. Each customer's own AI chat limits (per minute and hour, daily and monthly requests,
  tokens and cost) are checked by the Agent service: 429 `AI_RATE_LIMIT_EXCEEDED` or `AI_BUDGET_EXCEEDED`, with
  `limitType`, `limit`, `used` and `remaining` ([10-ai-usage-budgets.md](10-ai-usage-budgets.md)).
* **Ownership:** a customer asking for another customer's order gets 404, exactly like for a missing order.
* **Money** is a decimal amount plus an ISO currency code, for example `"amount": 39.99, "currency": "USD"`.

Roles: `CUSTOMER`, `SUPERVISOR`, `ADMIN`, and `SERVICE` (service tokens, never reachable through the gateway).
"Signed in" means any of the first three.

## User service (8081)

| Method | Path | Who | What it does |
|---|---|---|---|
| POST | `/api/v1/auth/register` | everyone | Creates a customer account. |
| POST | `/api/v1/auth/login` | everyone | Returns an access token (RS256 JWT) for email and password. |
| GET | `/api/v1/auth/.well-known/jwks.json` | everyone | The public keys services use to check tokens. |
| POST | `/api/v1/auth/service-token` | services only (blocked at the gateway) | Exchanges a service's client credentials for a `SERVICE` token. |
| GET | `/api/v1/users/me` | signed in | Your profile and roles. |
| PUT | `/api/v1/users/me` | signed in | Changes your name. |
| GET | `/api/v1/users` | ADMIN | Lists users. |
| GET | `/api/v1/users/{userId}` | ADMIN, SUPERVISOR | One user. |
| PUT | `/api/v1/users/{userId}/roles` | ADMIN | Replaces a user's roles. |
| PATCH | `/api/v1/users/{userId}/status` | ADMIN | Enables or disables an account. |

## Order & Payment service (8082)

| Method | Path | Who | What it does |
|---|---|---|---|
| POST | `/api/v1/orders` | CUSTOMER | Places an order: reserves stock, takes the payment, confirms. Optional `Idempotency-Key`. 503 `PAYMENT_OUTCOME_UNKNOWN` when the payment provider did not answer (the order is then cancelled automatically within about 15 minutes). |
| GET | `/api/v1/orders` | signed in | Customers get their own orders; staff may filter by `customerId`. |
| GET | `/api/v1/orders/{orderNumber}` | owner or staff | One order with its lines and refund status per line. |
| PATCH | `/api/v1/orders/{orderNumber}/status` | ADMIN | Fulfilment steps: PROCESSING, SHIPPED, DELIVERED. |
| POST | `/api/v1/orders/{orderNumber}/cancel` | CUSTOMER (owner) | Cancels a CONFIRMED or PROCESSING order and refunds the total automatically. 422 when it can no longer be cancelled. |
| GET | `/api/v1/orders/{orderNumber}/cancellation` | owner or staff | The cancellation and its refund. |
| GET | `/api/v1/orders/{orderNumber}/refunds` | owner or staff | Refund status of every line. |
| GET | `/api/v1/orders/{orderNumber}/refunds/eligibility?sku=` | owner or staff | Could this line be refunded now, and would it need a supervisor? Changes nothing. |
| POST | `/api/v1/orders/{orderNumber}/refunds` | CUSTOMER (owner) | Requests a refund of one line (`sku`, `reason`). 201 new, 200 when the line already had one, 422 with reasons when refused. |
| GET | `/api/v1/refunds/approvals` | SUPERVISOR, ADMIN | Refunds waiting for a decision. |
| GET | `/api/v1/refunds/approvals/{approvalId}` | SUPERVISOR, ADMIN | One approval with the refund's details and review reasons. |
| POST | `/api/v1/refunds/approvals/{approvalId}/approve` | SUPERVISOR, ADMIN | Approves; the payout starts. |
| POST | `/api/v1/refunds/approvals/{approvalId}/reject` | SUPERVISOR, ADMIN | Rejects with a required comment. Final for that line. |
| POST | `/api/v1/orders/{orderNumber}/items/{sku}/replacement` | CUSTOMER (owner) | Swaps a delayed line for an alternative the agent offered and the customer confirmed. Repeating it continues the same replacement and never refunds twice. |
| GET | `/api/v1/orders/{orderNumber}/replacements` | owner or staff | Replacements made in this order. |

## Inventory & Catalog service (8083)

| Method | Path | Who | What it does |
|---|---|---|---|
| GET | `/api/v1/inventory/categories` | everyone | Lists categories. |
| GET | `/api/v1/inventory/categories/{code}` | everyone | One category. |
| POST, PUT, DELETE | `/api/v1/inventory/categories[/{code}]` | ADMIN | Manages categories. |
| GET | `/api/v1/inventory/products` | everyone (`includeInactive=true`: ADMIN) | Searches the catalog (`category`, text `q`, `minPrice` and `maxPrice` inclusive, paging). `minPrice` above `maxPrice`: 400 `INVALID_PRICE_RANGE`. |
| POST | `/api/v1/inventory/mcp` | everyone on port 8083; a signed-in user through the gateway | The product-catalog MCP server: read-only catalog tools, resources and prompts for AI clients ([13-mcp-server.md](13-mcp-server.md)). |
| GET | `/api/v1/inventory/products/{sku}` | everyone | One product with specifications and availability. |
| GET | `/api/v1/inventory/products/{sku}/alternatives` | everyone | Products that could replace this one: same category and key specifications, in stock, price within the tolerance. |
| POST, PUT | `/api/v1/inventory/products[/{sku}]` | ADMIN | Creates or changes a product. |
| DELETE | `/api/v1/inventory/products/{sku}` | ADMIN | Deactivates a product (it stays for existing orders). |
| POST | `/api/v1/inventory/products/{sku}/delays` | ADMIN | Reports a delay; one `inventory.item.delayed` event per open order with this product. |
| GET | `/api/v1/inventory/stock/{sku}` | ADMIN, SUPERVISOR, SERVICE | Stock level: on hand, reserved, available, restock date. |
| PUT | `/api/v1/inventory/stock/{sku}` | ADMIN | Sets the stock level. |
| POST | `/api/v1/inventory/reservations` | SERVICE, ADMIN (blocked at the gateway) | Reserves stock for an order or a replacement option, all items or none. |
| GET | `/api/v1/inventory/reservations/{reservationRef}` | SERVICE, ADMIN (blocked at the gateway) | One reservation. |
| POST | `/api/v1/inventory/reservations/{reservationRef}/confirm` | SERVICE, ADMIN (blocked at the gateway) | Takes the reserved stock for good. |
| POST | `/api/v1/inventory/reservations/{reservationRef}/release` | SERVICE, ADMIN (blocked at the gateway) | Gives the reserved stock back. |

## Policy & Knowledge service (8084)

| Method | Path | Who | What it does |
|---|---|---|---|
| POST | `/api/v1/policies/ingest` | ADMIN | Uploads a policy (PDF or Markdown) with its metadata as a new version. See [06-rag-flow.md](06-rag-flow.md). |
| POST | `/api/v1/policies/search` | signed in | Finds the active policy text for a question, with source references. |
| GET | `/api/v1/policies/documents` | ADMIN, SUPERVISOR, SERVICE | Lists document versions (filters optional). |
| GET | `/api/v1/policies/documents/{id}` | ADMIN, SUPERVISOR | One document version. |
| GET | `/api/v1/policies/documents/{id}/chunks` | ADMIN, SUPERVISOR | The chunks it was split into. |
| GET | `/api/v1/policies/documents/{id}/history` | ADMIN, SUPERVISOR | Its status changes. |
| POST | `/api/v1/policies/documents/{id}/activate` | ADMIN | Makes this version the active one (publish a draft or roll back). |
| POST | `/api/v1/policies/documents/{id}/retire` | ADMIN | Withdraws this version without a replacement. |
| GET | `/api/v1/policies/qdrant` | ADMIN | Qdrant's version and how many policy chunks it holds. See [12-qdrant.md](12-qdrant.md). |
| POST | `/api/v1/policies/qdrant/sync` | ADMIN | Copies what changed now: missing chunks in, outdated points out; answers `added`, `removed`, `totalPoints`. Also happens by itself after every policy change and every 5 minutes. |
| POST | `/api/v1/policies/qdrant/search` | ADMIN | Searches the copy in Qdrant by meaning (`query`, optional `category`, `topK`, `minScore`). 409 `QDRANT_COLLECTION_MISSING` before the first sync. |

## Agent service (8085)

| Method | Path | Who | What it does |
|---|---|---|---|
| POST | `/api/v1/agent/chat` | CUSTOMER | Sends a message to the assistant (`sessionId`, `message`). JSON answer by default; server-sent events with `Accept: text/event-stream` (below). |
| GET | `/api/v1/agent/sessions/{sessionId}/messages` | CUSTOMER | The recent messages of one of your conversations: `role`, `text`, `at`, and for the assistant's answers `usage` and `latencyMs`, as in the chat answer below. |
| DELETE | `/api/v1/agent/sessions/{sessionId}` | CUSTOMER | Forgets one of your conversations. |
| POST | `/api/v1/agent/actions/{actionId}/confirm` | CUSTOMER | Submits an action the assistant prepared (refund, replacement choice, cancellation). The services decide again from scratch. |
| POST | `/api/v1/agent/actions/{actionId}/cancel` | CUSTOMER | Throws a prepared action away. |
| GET | `/api/v1/agent/replacement-proposals` | CUSTOMER | Your 10 latest replacement offers, newest first. |
| GET | `/api/v1/agent/escalations?status=OPEN&page=0&size=10` | SUPERVISOR, ADMIN | Chats the assistant handed to a person, each with its number of replies. `OPEN` (default) oldest first, `CLOSED` most recently closed first. 400 `INVALID_STATUS`, `INVALID_PAGE` (size 1 to 50). Used by the web app's Escalations page. |
| GET | `/api/v1/agent/escalations/{escalationId}` | SUPERVISOR, ADMIN | One case: a copy of the chat, the tools the assistant called, the replies sent. 404 `ESCALATION_NOT_FOUND`. |
| POST | `/api/v1/agent/escalations/{escalationId}/replies` | SUPERVISOR, ADMIN | Sends a reply to the customer as a notification (`message`, at most 2,000 characters; `close: true` also closes the case). Returns the case. 409 `ESCALATION_CLOSED` for a closed case. Audited. |
| POST | `/api/v1/agent/escalations/{escalationId}/close` | SUPERVISOR, ADMIN | Closes the case without a reply; the customer is not told. Returns the case. 409 `ESCALATION_CLOSED` when already closed. Audited. |
| GET | `/api/v1/agent/usage/me` | CUSTOMER | Your AI assistant usage: requests, tokens and cost in the current minute, hour, day and month, with your limits and what is left. Used by the web app's Assistant and profile pages. |
| GET | `/api/v1/agent/usage/budgets/{customerId}` | ADMIN | A customer's AI chat settings, the default limits, the limits in effect and the usage. Used by the web app's AI budget page. |
| PUT | `/api/v1/agent/usage/budgets/{customerId}` | ADMIN | Sets a customer's AI chat limits (or SUSPENDED); limits left out use the defaults. Audited. |
| GET | `/api/v1/agent/usage/summaries?customerIds=101,102` | ADMIN | The AI chat usage of up to 100 customers in one request (the admin users list). 400 `INVALID_CUSTOMER_IDS` for none or more than 100. |

A chat message refused by the customer's limits gets 429 (`AI_RATE_LIMIT_EXCEEDED`, `AI_BUDGET_EXCEEDED`), 403
`AI_CHAT_SUSPENDED`, or 503 `AI_USAGE_UNAVAILABLE` when the limits cannot be checked; the model is not called.
Examples and details: [10-ai-usage-budgets.md](10-ai-usage-budgets.md#api).

When the assistant is busy (too many messages use the model or wait for it), a chat message is refused at once with
503 `ASSISTANT_BUSY` and a `Retry-After: 60` header. Nothing was checked, reserved or saved, it does not count against
the customer's limits, and no case is opened: send the message again later
([05](05-agent-workflow.md#when-the-assistant-is-busy)).

```json
{
  "status": 503,
  "detail": "The assistant is busy helping other customers right now. Please send your message again in a minute.",
  "code": "ASSISTANT_BUSY",
  "retryAfterSeconds": 60,
  "correlationId": "..."
}
```

### The chat answer

```json
{
  "sessionId": "my-first-chat",
  "executionId": "008982ac-36a6-4d40-9c18-8fc809e1f00f",
  "status": "AWAITING_CONFIRMATION",
  "reply": "(the assistant's answer, checked by the reply guard)",
  "pendingActions": [{"actionId": "ACT-7K2M9QXA4B1C", "type": "REFUND_REQUEST", "orderNumber": "ORD-1001",
                      "sku": "SKU-MOU-001", "productName": "Wireless Mouse", "amount": 39.99, "currency": "USD",
                      "expectedOutcome": "AUTOMATIC", "expiresAt": "...", "...": "..."}],
  "escalationId": null,
  "toolCalls": [{"tool": "checkRefundEligibility", "arguments": {"orderNumber": "ORD-1001", "sku": "SKU-MOU-001"},
                 "outcome": "OK", "durationMs": 120}],
  "usage": {"inputTokens": 5367, "outputTokens": 61, "totalTokens": 5428},
  "model": "qwen3.5:4b",
  "promptVersion": "customer-agent-v4",
  "latencyMs": 52811
}
```

`status` is one of `ANSWERED`, `AWAITING_CONFIRMATION`, `ESCALATED` (then `escalationId` is the case number),
`TOOL_LIMIT_REACHED`, `NO_ANSWER`, `MODEL_UNAVAILABLE`, `MODEL_BUSY` (the model server answered that it is busy; no case
is opened, nothing was saved, and the reply asks the customer to send the message again in a minute). A pending action's
`type` is `REFUND_REQUEST`, `REPLACEMENT` or `ORDER_CANCELLATION`; it waits 30 minutes for the customer's confirmation.

`usage` adds up every model call of the message (one more call per tool round), and `latencyMs` is how long the assistant
worked on it. The web app shows both under each answer. The token numbers are null when the model did not finish an answer.

### Streaming the chat answer (server-sent events)

The same `POST /api/v1/agent/chat` answers as a stream of server-sent events when the request has
`Accept: text/event-stream`. Without that header (or with `Accept: application/json` or `*/*`) the answer is the JSON
above, so existing clients are not affected.

```bash
curl -N -X POST localhost:8080/api/v1/agent/chat -H "Authorization: Bearer $TOKEN" \
  -H 'Accept: text/event-stream' -H 'Content-Type: application/json' \
  -d '{"sessionId":"my-first-chat","message":"Where is my order ORD-1001?"}'
```

```text
event:progress
data:{"step":"THINKING","tool":null,"message":"Reading your message"}

event:progress
data:{"step":"TOOL","tool":"getOrderDetails","message":"Looking up the order"}

event:reply
data:{"sessionId":"my-first-chat","executionId":"...","status":"ANSWERED","reply":"Your order ORD-1001 ...", ...}
```

| Event | When | Data |
|---|---|---|
| `progress` | At once, then each time a tool starts | `step` (`THINKING` or `TOOL`), `tool` (the tool's name, or null), `message` (a fixed, short text for the customer) |
| `reply` | Last, when the answer is ready | Exactly the JSON answer above |
| `error` | Last, instead of `reply`, when the message could not be answered | `status`, `code`, `detail`, `correlationId`, like the problem details |

Things to know:

* **The answer text comes in one piece, at the end.** It is not streamed word by word, because the reply guard checks
  the whole answer before the customer may see any of it: an answer that claims "your refund has been paid" when
  nothing was paid is replaced (BRD NFR-1). The progress messages are fixed texts chosen by the tool that runs,
  never text written by the model.
* **Errors before the stream starts** (invalid request, missing token, the gateway's rate limit) are normal JSON
  problem details with their HTTP status, not events. A refusal by the customer's AI chat limits comes as the `error`
  event (status 429 or 403, with the code), and so does "the assistant is busy" (status 503, code `ASSISTANT_BUSY`).
* **Browsers:** `EventSource` cannot send a POST body or the `Authorization` header, so read the stream with
  `fetch()` (see `frontend/src/api/httpClient.js`, `postEventStream`).
* **Timeouts:** the gateway allows up to 300 s between two events. A stream is closed after 10 minutes at the latest.
* **Proxies** in front of the gateway must not buffer the response (nginx: `proxy_buffering off;`).
* If the client disconnects, the answer is still finished and saved with the conversation, so it appears in
  `GET /api/v1/agent/sessions/{sessionId}/messages`.

## Notification service (8086)

| Method | Path | Who | What it does |
|---|---|---|---|
| GET | `/api/v1/notifications` | CUSTOMER, SUPERVISOR, ADMIN | The caller's inbox, newest first: customers get their own notifications, supervisors and admins the shared supervisors' inbox (refund approvals, escalations). |
| POST | `/api/v1/notifications/{id}/read` | CUSTOMER, SUPERVISOR, ADMIN | Marks one notification as read. |

## Management endpoints

Each service serves `/actuator/health` and `/actuator/prometheus` on its own port. The gateway serves them on its
internal management port **8091**, never on the public port 8080.

## Example requests

The smoke tests in `scripts/` (`smoke-test-m1.sh` to `smoke-test-m5.sh`) call most of these endpoints through the
gateway with `curl` and check the answers, so they double as working examples. The "Try it" section of the main
README has short copy-and-paste examples.
