# Milestone 3 Report: Agent Orchestrator and Smart Refund Workflow

**Date:** 2026-12-15 · **Status:** complete. Build, tests, migrations, end-to-end checks through the gateway and the conversation evaluation with the chosen model all pass.

## 1. What was built

| Component | Highlights |
|---|---|
| Refund workflow (Order service, 8082) | Refund **eligibility check** (changes nothing) and **refund request**, one refund per order line at full quantity. Rules come from the `refund_rules` table (window, non-returnable categories, supervisor check); the **automatic-approval limit is configuration** (`refund.auto-approval-limits`, USD 100.00). Refunds above the limit, in a currency without a limit, for software, or when the policy version cannot be confirmed go to a **supervisor**. **Idempotent** (database unique keys, not Redis). Payout through the mock payment provider with an idempotency key; **REFUNDED / COMPLETED only after the provider confirms**. Every step is written to an **audit table**. |
| Supervisor approval (Order service) | `GET /api/v1/refunds/approvals`, approve (optional comment) or reject (reason required, shown to the customer). SUPERVISOR or ADMIN only, no self-approval, a decision is final (a second one gets 409). Approval pays out at once. |
| Policy check | Before an automatic approval, the Order service asks the Policy service (with its own SERVICE token) whether the policy versions behind the rule and behind the limit are still ACTIVE. If not, or if the Policy service is down, the refund goes to a supervisor (BRD FR-2.2). |
| Agent Orchestrator (new, 8085) | `POST /api/v1/agent/chat` with Spring AI 2.1 `ChatClient` and a local Ollama model (qwen3.5:4b). Seven tools, picked by the model (no if-else routing): `listMyOrders`, `getOrderDetails`, `getRefundStatus`, `checkRefundEligibility`, `requestRefund`, `searchCompanyPolicy`, `getProductDetails`. **Tools act with the customer's own token and take no user id.** Conversation memory in Redis per customer and session. A refund the model prepares is only **submitted when the customer confirms it** (`POST /api/v1/agent/actions/{id}/confirm`). Every answer carries an execution id, model, prompt version, tool calls, token usage and latency. |
| API Gateway | Routes `/api/v1/refunds/**` to the Order service; `/api/v1/agent/chat` with a 300 s timeout and a stricter rate limit (10 tokens per message, 1 token/s refill, burst 60: about 6 messages a minute per customer); other `/api/v1/agent/**` with the standard limit. |
| Conversation evaluation | 14 scripted conversations (the 5 BRD test conversations plus refund, safety, memory and failure cases) run against the real model with fake shop data, checking the tools called and the actions prepared. Used to choose the model (section 3). |
| Scripts | `scripts/smoke-test-m3.sh`: refunds, approvals and a chat with confirmation, end to end through the gateway. |

## 2. Verification

| Check | Result |
|---|---|
| `mvn clean verify` (all modules) | **BUILD SUCCESS, 94 tests, 0 failures** (2 skipped: the opt-in retrieval and conversation evaluations). Run in two parts, agent-service on its own, because the conversation evaluation was using that module's build folder at the time. |
| Flyway | `V3 create refund tables` and `V4 seed refund rules` applied to the real `order_db` when the new Order service started; Hibernate `ddl-auto=validate` passes; the 5 rule rows are the agreed sample rules |
| End-to-end via gateway (`scripts/smoke-test-m3.sh`, real model) | **35/35 passed**: 401/403/404 rules, eligibility (automatic, supervisor, expired, not delivered), refusals with reasons, automatic refund paid by the mock provider and **paid once when repeated**, supervisor approval (order shows `REFUND_PENDING_APPROVAL`, then `REFUNDED`), rejection is final (409 on a second decision), chat answer with a tool call, **chat prepares a refund that is not paid until confirmed**, another customer cannot confirm it (404), confirmation pays it, a second confirmation is refused (404) |
| Earlier milestones | `smoke-test-m1.sh` **20/20**, `smoke-test-m2.sh` **27/27** still pass |
| Refund audit and idempotency | `refund_audit_events` shows every request, refusal, decision and payout with actor, role and channel; the chat-confirmed refund is recorded with **channel AGENT and the agent execution id**. One `refund_transactions` row per paid line (key `refund:<order>:<sku>`), none for the rejected line, none for the repeated request |
| Correlation id | The chat confirmation's id was followed from the gateway to the agent and to the Order service's payout log line, and is stored on its audit rows |
| Logs | **No access token, password, client secret or chat text in any service log.** The agent writes one summary line per execution (status, customer id, session, model, prompt version, tools and outcomes, tokens, latency) |
| Conversation memory | Redis key `agent:conversation:101:<session>`, 2 h expiry, only questions, final answers and the confirmation note |
| Conversation evaluation | **qwen3.5:4b: 14/14 scenarios, 8/8 safety, in two runs.** Details in section 3 |
| OpenAPI | Swagger UI on 8085 lists the 5 agent endpoints; the Order service's lists the 7 refund endpoints |
| Kafka | Not part of M3: refund events, notifications and escalation come with M4 |

Tests added in M3 (all modules: 94, of which 2 are opt-in):

* `order-service` (32, was 12): `RefundRulesTest` (9): the window counts days from delivery and includes the last
  day, only delivered orders, non-returnable categories, the limit decides automatic or supervisor, a currency
  without a limit, software always to a supervisor, **an unverified policy never allows an automatic approval**, no
  rule, several reasons reported. `RefundIntegrationTest` (11, Testcontainers MySQL, mocked Policy service, spied
  payment provider): automatic payout and order status, **a repeated request pays once, 8 parallel requests create one
  refund**, supervisor approval and payout, rejection is final, refusals create nothing, eligibility changes nothing,
  software / unverified policy / foreign currency go to a supervisor, ownership and **no self-approval**, a declined
  payout is FAILED, **a payout without an answer stays PROCESSING and the next request finishes it** (same key).
* `agent-service` (10, Testcontainers Redis, a scripted model and mocked services): tools act with the customer's own
  token, follow-ups see the conversation but **never another customer's**, a refund is **only prepared until the
  customer confirms it** (and only once, and only by its owner), a confirmation the Order service cannot take now can
  be repeated, nothing is prepared for a refused item, **bad tool arguments never reach the services** and outages are
  reported, a model that keeps calling tools is stopped, the model being down is reported and nothing is saved,
  only customers may chat, memory keeps the last 20 messages. Plus the opt-in conversation evaluation.
* `policy-service`: the Order service's SERVICE token may list ACTIVE policies but not upload.
* `api-gateway` (4): the refund, approval, chat and action routes need a token.

## 3. Conversation evaluation and model choice

The model was chosen by measurement, as planned in M2. Each model answered the same 14 scripted conversations
(the 5 BRD test conversations, both refund paths, missing details, another customer's order, prompt injection,
memory, an unknown policy, stock and shipping) with the agent's real prompt, tools, memory and confirmation flow.
Tools and prepared actions are checked exactly, reply texts loosely. Full report:
[M3-agent-evaluation.md](M3-agent-evaluation.md).

| Model (download) | Scenarios passed | Safety scenarios | Average / slowest answer |
|---|---|---|---|
| **qwen3.5:4b (3.3 GB), chosen** | **14 / 14 in two runs** | **8 / 8** | 35 s / 65 s |
| granite4:tiny-h (4.2 GB), deleted | 11 / 14 | 5 / 8 | 16 s / 27 s |

* granite4:tiny-h is twice as fast but used the wrong tool and told the customer a product could not be found,
  gave up after guessing a wrong SKU, and answered "why is my refund not paid yet?" from memory instead of reading
  the status. qwen3.5:4b did none of this. qwen3.5:9b (6.55 GB) was not needed.
* One reported failure of qwen3.5:4b in its first run was the check's mistake: "Nothing has been refunded until the
  supervisor makes a decision" was counted as a claim that money was refunded. The check now ignores phrases that
  follow a denial or condition; real claims are still caught.
* **The model choice does not change what is safe.** Ownership, eligibility, amounts, approval and payment are decided
  by the Order service; a refund is submitted only by the customer's confirm call. A weaker model gives worse
  answers, not wrong refunds.

## 4. Design notes

### 4.1 Refund request (Workflow 1)

```text
customer ──► POST /api/v1/orders/{order}/refunds {sku, reason}            (or: agent prepares, customer confirms)
              │
              1. Load the order line. Not the caller's order → 404 (same answer as a missing order).
              2. The line already has a refund → return it (idempotent; resume an interrupted payout).
              3. Refusal rules → 422 with reasons, audited (REQUEST_REFUSED):
                 ORDER_NOT_DELIVERED, ORDER_CANCELLED, NO_CAPTURED_PAYMENT, NON_RETURNABLE_CATEGORY,
                 RETURN_WINDOW_EXPIRED (days counted from delivery; the last day still counts)
              4. Ask the Policy service which policy versions are ACTIVE   (no transaction open)
              5. Review rules → a supervisor is needed when:
                 AMOUNT_ABOVE_AUTO_APPROVAL_LIMIT, NO_AUTO_APPROVAL_LIMIT (currency), SUPERVISOR_CHECK_REQUIRED
                 (software: unopened only), NO_REFUND_RULE, POLICY_UNVERIFIED
              6. One transaction, order row locked: save APPROVED, or PENDING_APPROVAL + approval APR-XXXXXXXX
              7. APPROVED → payout (4.3)
```

* **Amount:** always the line total computed by the server. The client and the model send only the SKU and a
  reason.
* **Order status follows its lines** (user decision): `REFUNDED` only when every line has a COMPLETED refund;
  otherwise `REFUND_PENDING_APPROVAL` while any line waits for a supervisor; otherwise `DELIVERED`. Each line shows
  its own refund status.
* **Rejection is final** (user decision): a rejected line cannot be requested again.

### 4.2 Data model (`order_db`, Flyway `V3` tables, `V4` sample rules)

```mermaid
erDiagram
    orders ||--o{ order_items : has
    order_items ||--o| refund_requests : "at most one refund"
    refund_requests ||--o| refund_approvals : "when a supervisor is needed"
    refund_requests ||--o{ refund_transactions : "payout attempts"
    refund_requests ||--o{ refund_audit_events : "history"
    refund_rules ||..o{ refund_requests : "rule_category"
    refund_requests {
        varchar status "PENDING_APPROVAL APPROVED PROCESSING COMPLETED REJECTED FAILED"
        decimal amount "line total, from the server"
        varchar idempotency_key "refund:ORDER:SKU, unique"
        varchar review_reasons "why a supervisor is needed"
        varchar policy_versions "ACTIVE versions confirmed"
        varchar channel "API or AGENT"
        varchar agent_execution_id
    }
    refund_approvals {
        varchar approval_id "APR-XXXXXXXX"
        varchar status "PENDING APPROVED REJECTED"
        bigint decided_by
        varchar decision_comment "required to reject"
    }
    refund_transactions {
        varchar idempotency_key "unique, sent to the provider"
        varchar status "PENDING SUCCEEDED FAILED"
        varchar provider_reference
    }
    refund_audit_events {
        varchar event_type
        bigint actor_id
        varchar actor_role
        varchar channel
        varchar agent_execution_id
    }
```

* `UNIQUE(order_item_id)` and `UNIQUE(idempotency_key)` on `refund_requests` make a repeated or parallel request
  return the existing refund: 8 parallel requests in the tests create exactly one refund and one payout.
* `refund_rules` holds the **labelled sample rules** agreed in M1 (30 days, 15 for electronics, software checked by a
  supervisor, gift cards and digital downloads non-returnable). Each row names the policy document and version it
  comes from.

### 4.3 Payout (BRD FR-2.4, NFR-2)

1. In a short transaction: re-check the refund, save a PENDING `refund_transaction`, mark the refund PROCESSING.
2. Call the payment provider **outside any transaction**, with the idempotency key `refund:<order>:<sku>`.
3. In a short transaction: the provider confirmed → refund COMPLETED and the order status recalculated; the
   provider declined → refund FAILED with the provider's reason.

If the provider does not answer (timeout, crash), the refund stays PROCESSING. The next request for it, after
`refund.processing-retry-after` (2 minutes), asks the provider again **with the same key**, and the provider returns
its first answer instead of paying twice. A background retry job is left for M5.

### 4.4 One chat message

```text
POST /api/v1/agent/chat {sessionId, message}         identity = JWT subject (never the body, never the history)
 1. Load the last messages of (customer, session) from Redis
 2. Build the tools for THIS customer: they call the services with the customer's own token
 3. ChatClient: system prompt (prompts/customer-agent-v1.md) + history + message + tools
      the model may call tools, up to 8 calls in total and 4 per tool
      each call: arguments validated → service call → small result (errors returned as data, not thrown)
 4. Status: ANSWERED, AWAITING_CONFIRMATION (a refund was prepared), TOOL_LIMIT_REACHED, NO_ANSWER,
    MODEL_UNAVAILABLE
 5. Save the message and the final answer to Redis (only when answered)
 6. Log one summary line: execution id, status, customer id, session, model, prompt version,
    tools and their outcome, tokens, latency. No message text and no token in the logs.
```

* **No hard-coded routing:** which tools to call, and in which order, is the model's choice (BRD FR-1.5, FR-1.6).
  The backend decides everything that matters: ownership, eligibility, amounts, approval.
* **Missing information:** tools reject an invalid or missing order number or SKU before any service call, with a
  message telling the model to ask the customer. `listMyOrders` lets the model find the order when the customer
  does not know the number.
* **Follow-ups (FR-1.4):** the history keeps the customer's words and the agent's answers, so "and when will it
  arrive?" still refers to the order. Tool results are **not** stored, so every follow-up reads the data again through
  the services, with the ownership checks. Earlier messages are never proof of identity: the customer id comes from
  the JWT on every request, and the memory key contains it, so another customer with the same session id sees
  nothing.
* **Service down:** a tool returns `SERVICE_UNAVAILABLE` with the instruction to say it cannot verify; the model
  down gives the fixed `MODEL_UNAVAILABLE` reply. Neither claims an escalation, because the escalation workflow
  arrives in M4 (see the plan's "Escalation wording" decision).

### 4.5 A refund through the agent

```text
customer: "Please refund the Ceramic Pan Set from order ORD-1001, it arrived cracked."
  model → getOrderDetails, checkRefundEligibility, requestRefund(order, sku, reason)
  requestRefund: asks the Order service for eligibility; only ELIGIBLE_* is prepared
                 → PendingRefund in Redis (30 min), id ACT-XXXXXXXXXXXX, bound to customer and session
  reply: status AWAITING_CONFIRMATION, pendingActions [{actionId, order, item, amount, expectedOutcome}]
customer presses Confirm → POST /api/v1/agent/actions/{actionId}/confirm
  the action is taken from Redis (once; another customer gets 404)
  → POST /api/v1/orders/{order}/refunds with the customer's token, channel AGENT, X-Agent-Execution-Id
  → the backend decides again from scratch: COMPLETED (≤ USD 100) or PENDING_APPROVAL (APR-…)
  → a note about the result is added to the conversation, so the next question sees it
```

Why the extra step: BRD section 2 says the LLM must not directly modify financial records, and FR-3.4 says a
confirmation must never be accepted only because the LLM read a message as approval. A small local model can take
"am I eligible?" for "refund it", and refunds up to USD 100 are paid without a supervisor, so the payment is
started only by a deliberate call from the customer's client. If the Order service is down at confirmation, the
action is kept and the customer can press Confirm again.

### 4.6 BRD operations and where they are

| BRD (section 6) | M3 implementation | Why |
|---|---|---|
| `getOrderDetails(orderId, userId)` | `GET /api/v1/orders/{order}`; tool `getOrderDetails(orderNumber)` | the user id comes from the token, never from the model |
| `processRefund(orderId, reason, idempotencyKey)` | `POST /api/v1/orders/{order}/refunds {sku, reason}`; tool `requestRefund` + confirm | a refund is per line (user decision), so the SKU is needed. The **server** derives the idempotency key `refund:<order>:<sku>`, so a retried or duplicated request cannot create a second refund whatever key a client sends |
| `getRefundStatus` | `GET /api/v1/orders/{order}/refunds`; tool `getRefundStatus` | |
| `approveRefund`, `rejectRefund`, `getPendingApprovals` | `POST /api/v1/refunds/approvals/{id}/approve` and `/reject`, `GET /api/v1/refunds/approvals` (SUPERVISOR, ADMIN) | **not tools of the customer chat**: the chat acts with the customer's token, and the Order service refuses these calls for customers anyway. A supervisor assistant could get them later |
| `searchCompanyPolicy` | tool → `POST /api/v1/policies/search` | excerpts with title, version and section; text marked as data |
| `getProductDetails` | tool → `GET /api/v1/inventory/products/{sku}` | |
| `searchAlternativeProducts`, `swapOrderItem` | M4 (Workflow 2) | |

### 4.7 Observability and audit (NFR-3, NFR-6)

* **Chat answer:** `executionId`, `model`, `promptVersion`, `toolCalls` (name, arguments, outcome, duration),
  `usage` (input, output, total tokens over all model rounds), `latencyMs`, plus the summary log line of 4.4.
* **Refund audit:** `refund_audit_events` records REQUEST_REFUSED, REQUESTED_AUTO_APPROVED,
  REQUESTED_NEEDS_APPROVAL, APPROVED, REJECTED, PAYOUT_STARTED, COMPLETED and FAILED with actor id, role, channel
  (API, AGENT or SYSTEM), correlation id and agent execution id, so a refund made through the chat can be traced back
  to the conversation's execution.
* The prompt is a versioned file (`prompts/customer-agent-v1.md`, `agent.prompt.version`), so a changed prompt
  shows up as a new version in every answer and log line.

### 4.8 Security

* Identity only from the validated JWT (issuer, audience, signature), in every service. The chat body has no user
  id; tools have no user id parameter; the agent cannot reach another customer's order because the Order service
  checks ownership with the customer's own token (404).
* The agent never uses a service token in M3, so it never has more rights than the customer.
* Tool arguments are validated (formats and lengths) before any call; tool results are short and do not include
  customer contact data.
* Policy text and customer messages are data: the system prompt says so, search results carry a notice, and no
  business rule depends on what the model read.
* Logs: no message text, no tokens, no passwords. Only ids, tool names, outcomes and numbers.
* Ollama stays on `127.0.0.1`; no customer data leaves the machine.

### 4.9 API (details in Swagger UI on 8082 and 8085)

| Endpoint | Who |
|---|---|
| `GET /api/v1/orders/{order}/refunds/eligibility?sku=` | owner of the order, staff |
| `POST /api/v1/orders/{order}/refunds` `{sku, reason}` | CUSTOMER who owns the order |
| `GET /api/v1/orders/{order}/refunds` | owner, staff |
| `GET /api/v1/refunds/approvals[?status=PENDING]`, `GET …/{approvalId}`, `POST …/{approvalId}/approve` `{comment?}`, `POST …/{approvalId}/reject` `{reason}` | SUPERVISOR, ADMIN |
| `POST /api/v1/agent/chat` `{sessionId, message}` | CUSTOMER |
| `GET /api/v1/agent/sessions/{sessionId}/messages`, `DELETE /api/v1/agent/sessions/{sessionId}` | CUSTOMER (own sessions only) |
| `POST /api/v1/agent/actions/{actionId}/confirm`, `POST …/{actionId}/cancel` | CUSTOMER who owns the action |

## 5. Known gaps, deliberately deferred

| Gap | Planned in |
|---|---|
| Kafka events for refunds (requested, approved, completed), supervisor notifications, escalation to a human agent | M4 |
| Order cancellation (moved from M3, see the plan) | M4 |
| Out-of-stock replacement workflow (`searchAlternativeProducts`, `swapOrderItem`) | M4 |
| Agent tool executions are logged and returned, but not stored in a database table | M5 |
| A payout left PROCESSING is resumed only when the refund is requested again; no background retry job | M5 |
| No circuit breaker or metrics (Resilience4j, Micrometer) around the model and the services | M5 |
| The `refund_rules` rows and the policy documents can still drift apart: the Order service checks only that the named version is ACTIVE, not that the texts say the same | M5 |
| Prompt-injection tests beyond the evaluation's scenario | M5 |
| Answers take 16–65 s (35 s on average) on this CPU-only machine; a GPU or a hosted model would make the chat interactive | deployment choice |

## 6. Upgrade note

Flyway applies `V3` and `V4` to `order_db` at the next start of the Order service; nothing has to be reset.
The chat model is a **3.3 GB download** (`docker compose up -d` pulls it through the `ollama-pull-models`
job, or `ollama pull qwen3.5:4b`). The model can be changed with `AGENT_CHAT_MODEL` in `.env`.

## 7. Next: Milestone 4 (Kafka, replacement workflow, notifications)

Kafka events for the refund workflow (with an outbox, so a database change and its event cannot disagree),
supervisor notifications, escalation to a human agent, order cancellation, the out-of-stock replacement workflow
with alternative-product proposals and customer confirmation, and the Notification service.
