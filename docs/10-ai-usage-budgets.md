# 10. AI chat rate limits, token usage and budgets

Every customer message to the AI assistant passes one central check before the language model is called: the
customer's rate limits and budget. Every model call is measured, and what each message really used (tokens, how they
were counted, and their cost) is recorded per customer. Built after Milestone 5, from the DRD "Centralized AI Chat
Rate Limiting, Token Usage Tracking, and Per-User Budget Management".

| Where | What |
|---|---|
| `agent-service`, package `com.ecom.agent.usage` | Everything below. `AiUsageService` is the one entry point. |
| `agent_db`: `ai_user_budgets`, `ai_usage_records` | Per-customer settings and the usage records (Flyway `V3__create_ai_usage_tables.sql`). |
| `agent.usage.*` in the agent's `application.yml` | Default limits, switches, reservation, prices. |
| `GET /api/v1/agent/usage/me`, `GET`/`PUT /api/v1/agent/usage/budgets/{customerId}` | The customer's own usage; administrators' budget settings. |

The customer is always the user id from the validated token, never an id in a request body or anything the model
says.

## One chat message

```mermaid
sequenceDiagram
    autonumber
    participant C as Customer
    participant CS as AgentChatService
    participant U as AiUsageService
    participant DB as agent_db (MySQL)
    participant M as Model (Ollama)

    C->>CS: POST /api/v1/agent/chat (JWT)
    CS->>U: reserveChat(customer from token, execution id)
    U->>DB: create ai_user_budgets row if missing
    U->>DB: begin, then SELECT ... FOR UPDATE (the customer's row)
    U->>DB: add up usage: last minute, last hour, today, this month
    alt a limit is reached
        U-->>CS: UsageRefusedException
        CS-->>C: 429 (403 when suspended), the model is not called
    else allowed
        U->>DB: INSERT usage record RESERVED (an allowance held), then commit
        loop each tool round
            CS->>M: model call (ModelUsageAdvisor counts it)
            M-->>CS: answer or tool call, with token counts
        end
        CS->>U: settleChat(execution id, measured usage, outcome)   [always, in finally]
        U->>DB: UPDATE record SETTLED: real tokens, prices, cost
        CS-->>C: the answer (unchanged)
    end
```

1. **Lock.** The customer's row in `ai_user_budgets` is locked with `SELECT ... FOR UPDATE`. Every request of the
   same customer, on every instance of the agent service, waits here, so they are checked one at a time. Other
   customers are not affected. (The row is created the first time a customer chats, with no overrides.)
2. **Add up.** One query sums the customer's chat records for the four windows. A request still running counts
   with its reservation; a finished one with its real usage.
3. **Check** (`UsageLimits`, the order below). The first limit reached refuses the message: no record is written,
   the model is not called, nothing is saved in the conversation.
4. **Reserve.** A `RESERVED` record holds an estimated allowance (`agent.usage.reservation`, 21,000 tokens by
   default, and their cost). The transaction commits: a parallel request of the same customer now sees it.
5. **Run.** The chat runs exactly as before. `ModelUsageAdvisor` (registered on the `ChatClient`) sees each model
   call, also the tool rounds, and adds its tokens to the request's `ModelUsageMeter`.
6. **Settle.** In a `finally` block, whatever the outcome (answer, escalation, error, timeout), the reservation is
   replaced by the real usage: `status = SETTLED`, tokens, usage type, prices and cost. The unused part of the
   reservation is released by this.
7. **Expire.** If the instance stops while the model answers, nothing settles the record. `ReservationExpiryJob`
   (every 60 s, every instance) marks records still `RESERVED` after 15 minutes as `EXPIRED`: their reserved tokens
   and cost no longer count, the request itself still does.

### Usage above the reservation

The reservation is an estimate. When a message uses more (many tool rounds, a long conversation), the real usage is
recorded in full, the customer may end up above a token or cost limit, and the **next** message is refused until the
window renews. A message is never cut off halfway: stopping the model mid-answer would leave the customer without an
answer and could leave a prepared action half explained. Raise `agent.usage.reservation.input-tokens` if this happens
often (the log line "Agent execution ... finished" shows each message's tokens).

### Failures, retries and crashes

| What happens | Result |
|---|---|
| The assistant is busy (too many messages for the model, [05](05-agent-workflow.md#when-the-assistant-is-busy)) | Refused with 503 `ASSISTANT_BUSY` before the limits are checked: nothing is reserved or recorded, and the message does not count. |
| The model cannot be reached (connection refused, unknown host, connect timeout) | Settled with usage type `NONE`, 0 tokens. The request counts as a request. |
| The model server answers that it is busy (HTTP 503, or 429 from a server or proxy that limits requests) | Like a model that cannot be reached: it did no work, so usage type `NONE`, 0 tokens for that call. The request counts as a request (status `MODEL_BUSY`). |
| The model fails after it got the prompt (timeout, error answer) | The prompt is counted with a tokenizer, usage type `ESTIMATED`. |
| A tool round succeeded, a later one failed | Both are counted: the first as reported, the second estimated. |
| The tool-call limit is reached | Every call made is counted, as reported. |
| `settleChat` is called twice (a retry, a duplicate) | The second call changes nothing: the `UPDATE` only matches a record that is still open. |
| The answer arrives after the reservation expired | It is still settled, so its real usage counts. |
| The instance stops while answering | The reservation expires after 15 minutes (step 7). |
| Recording the usage fails (database down after the answer) | The customer still gets the answer; the failure is logged and the reservation expires. |
| The usage database is down before the model call | The message is refused, 503 `AI_USAGE_UNAVAILABLE`, while any limit is switched on (fail closed). With every limit switched off it goes ahead without a record. |

A model call that never reached the model server is repeated once inside the call itself (`ChatClientConfig.modelCallRetry`;
timeouts and error answers are never repeated, see [05](05-agent-workflow.md#when-the-assistant-is-busy)). That repeat
is invisible to the advisor: the attempt that succeeded is the one counted.

## Limits

| `limitType` | Window | Refused when | Switch | Answer |
|---|---|---|---|---|
| `ACCOUNT_SUSPENDED` | | the customer's status is `SUSPENDED` | always checked | 403 `AI_CHAT_SUSPENDED` |
| `REQUESTS_PER_MINUTE` | the last 60 seconds | requests ≥ limit | `rate-limit` | 429 `AI_RATE_LIMIT_EXCEEDED` |
| `REQUESTS_PER_HOUR` | the last 60 minutes | requests ≥ limit | `rate-limit` | 429 `AI_RATE_LIMIT_EXCEEDED` |
| `DAILY_REQUESTS` | today, from midnight in `time-zone` | requests ≥ limit | `budget-enforcement` and the customer's `budgetEnabled` | 429 `AI_BUDGET_EXCEEDED` |
| `MONTHLY_REQUESTS` | this calendar month | requests ≥ limit | same | 429 `AI_BUDGET_EXCEEDED` |
| `DAILY_TOKENS` | today | used + reservation > limit | same | 429 `AI_BUDGET_EXCEEDED` |
| `MONTHLY_TOKENS` | this calendar month | used + reservation > limit | same | 429 `AI_BUDGET_EXCEEDED` |
| `MONTHLY_COST` | this calendar month | cost + reserved cost > limit | same | 429 `AI_BUDGET_EXCEEDED` |

The checks run in this order and the first one reached is reported. A request counts in every window from the moment
it was let through (`created_at`), whatever its outcome. Refused requests are not recorded and do not count. Records
are never deleted: windows are computed from the timestamps, so a new day or month needs no reset job, and the
history stays complete. All times come from the application's clock, never from the database's `NOW()`.

Replacement-offer drafts (written by the agent on its own, not asked for by the customer) are recorded with purpose
`PROPOSAL_MESSAGE` but **not** counted in any customer limit (business decision). Policy-search embeddings (in the
Policy service) are not recorded at all: they are small, run on the local embedding model, and are a search cost of
the shop rather than of a customer's chat (business decision, documented here as a known gap).

### The gateway

The gateway's `agent-chat` route keeps a Redis rate limit as a coarse ceiling against floods: 60 requests at once,
then one per second per user (`requestedTokens: 1`). It is the same for everyone and protects the agent service
itself. The per-customer limits above are enforced by the agent service, which knows the customer's settings and
usage. (Before, the gateway alone allowed about 6 messages a minute.)

## Configuration

`agent-service/src/main/resources/application.yml`:

```yaml
agent:
  usage:
    rate-limit:
      enabled: true          # requests per minute and per hour
    budget-enforcement:
      enabled: true          # daily and monthly requests, tokens and cost
    time-zone: UTC           # where a day and a month start
    chat-provider: ollama    # to find the chat model's price
    default-budget:          # every customer without an override
      requests-per-minute: 6
      requests-per-hour: 60
      daily-request-limit: 100
      monthly-request-limit: 1500
      daily-token-limit: 1000000
      monthly-token-limit: 15000000
      monthly-cost-limit: 20.00
    reservation:
      input-tokens: 20000    # one message with tools uses about 5,000-15,000 on the local model
      output-tokens: 1000
      expire-after: 15m
      expiry-check-interval: 60s
    pricing:
      currency: USD
      models:
        - provider: ollama
          model: qwen3.5:4b
          input-cost-per-million-tokens: 0
          output-cost-per-million-tokens: 0
          version: local-zero-cost
```

Every value can be set with an environment variable in the usual Spring way, for example
`AGENT_USAGE_DEFAULTBUDGET_DAILYREQUESTLIMIT=200` or `AGENT_USAGE_BUDGETENFORCEMENT_ENABLED=false`. The service does
not start with an invalid value (a limit below 1, a negative cost, a currency that is not three capital letters).

**Per-customer settings** are stored in `ai_user_budgets` and changed by an administrator through the API (below).
Each limit is either an override or `NULL`, which means "use the default", so changing a default applies to every
customer who has no override for that limit. `status SUSPENDED` turns the AI chat off for the customer;
`budgetEnabled false` removes the request, token and cost budget (the rate limits stay).

**Prices.** Input and output tokens have their own price per million tokens, per provider and model. The prices and
the `version` label are stored with each record, so a cost calculated earlier stays explainable after a price change.
The local model costs 0; an internal cost per token can be set instead. A paid provider is added the same way:

```yaml
        - provider: example-provider
          model: example-model
          input-cost-per-million-tokens: 2.00
          output-cost-per-million-tokens: 10.00
          version: 2026-12
```

A model without a price (for example after changing `AGENT_CHAT_MODEL`) is recorded without a cost (`cost` is NULL)
and does not count toward the cost limit; a warning is logged once per model.

**Provider and model.** A record's `provider` is the API of the chat model server (`agent.usage.chat-provider`, set
with `AGENT_CHAT_PROVIDER`): `ollama`, or `openai` for a server with the OpenAI chat API such as the shop's own vLLM on a
GPU ([11](11-model-serving-and-load-tests.md)). `openai` there does not mean the company OpenAI. The model name is
`agent.usage.chat-model` (`AGENT_CHAT_MODEL`), the same on every server, and both `ollama` and `openai` entries for
`qwen3.5:4b` and `qwen3.5:9b` are priced 0 (`local-zero-cost`, `self-hosted-zero-cost`). To see what the chat costs on a
GPU server, set an internal price: the server's price per hour divided by the millions of tokens it serves per hour
(the model-server load test measures that).

## Token tracking and cost

| Usage type | When | How the tokens are known |
|---|---|---|
| `ACTUAL` | The provider reported the tokens of every call (Ollama does: `prompt_eval_count`, `eval_count`; so do vLLM and other OpenAI-API servers: `usage`) | As reported |
| `ESTIMATED` | At least one call had no token counts, or failed after reaching the model | Counted with the JTokkit tokenizer from Spring AI. Not the model's own tokenizer, and tool definitions are not counted: an approximation, always marked as one |
| `NONE` | The model was not used (connection refused) | 0 |

A chat message calls the model once per tool round: `model_calls` says how many, and the tokens are the sum. The cost
is `input tokens × input price / 1,000,000 + output tokens × output price / 1,000,000`, rounded to 6 decimals. The
existing chat answer (`usage.inputTokens`, `usage.outputTokens`) and `agent_executions` are unchanged.

No message text, prompt or answer is stored in the usage records or written to their log lines.

## Database

```mermaid
erDiagram
    ai_user_budgets |o..o{ ai_usage_records : "customer_id (no FK)"
    ai_user_budgets {
        bigint customer_id PK "the user id from the token"
        varchar status "ACTIVE or SUSPENDED"
        boolean budget_enabled
        int requests_per_minute "NULL: the default"
        int requests_per_hour
        int daily_request_limit
        int monthly_request_limit
        bigint daily_token_limit
        bigint monthly_token_limit
        decimal monthly_cost_limit
        bigint updated_by "the administrator, NULL: created on first use"
    }
    ai_usage_records {
        bigint id PK
        varchar request_id "agent execution id or proposal id, unique with purpose"
        varchar purpose "CHAT or PROPOSAL_MESSAGE"
        bigint customer_id
        varchar session_id
        varchar correlation_id
        varchar status "RESERVED, SETTLED, EXPIRED"
        varchar request_status "ANSWERED, ESCALATED, MODEL_UNAVAILABLE, ..."
        varchar provider
        varchar model
        int reserved_tokens
        decimal reserved_cost
        int model_calls
        int input_tokens
        int output_tokens
        int total_tokens
        varchar usage_type "ACTUAL, ESTIMATED, NONE"
        decimal input_price_per_million
        decimal output_price_per_million
        varchar pricing_version
        decimal cost
        char currency
        timestamp created_at "when the request started: its day and month"
        timestamp settled_at
    }
```

Indexes: `UNIQUE (purpose, request_id)` (a request is recorded once), `(customer_id, purpose, created_at)` (the
window sums), `(status, created_at)` (the expiry job).

## API

| Method | Path | Who | What it does |
|---|---|---|---|
| GET | `/api/v1/agent/usage/me` | CUSTOMER | Your usage and limits. The id comes from the token; there is no id to choose. |
| GET | `/api/v1/agent/usage/budgets/{customerId}` | ADMIN | A customer's settings (`overrides`, null when none), the configured `defaults`, the limits in effect and usage. |
| PUT | `/api/v1/agent/usage/budgets/{customerId}` | ADMIN | Replaces a customer's settings; audited in `workflow_audit_events` (workflow `AI_BUDGET`). |
| GET | `/api/v1/agent/usage/summaries?customerIds=101,102` | ADMIN | The usage of up to 100 customers in one request (each once, in the order asked), for the users list. More ids, an id below 1 or none: 400. |

Customers see their own usage on the **Assistant page** of the web app (`/assistant`), under the chat: a folded
line "Your usage today: 3 of 100 messages" that opens the usage table (allowed, used, left, "Not checked" for a limit
that is switched off). It is loaded again after every message, and a suspended customer sees a notice above the chat. The customer's
profile page (`/profile`) shows the same usage table, open, in an "AI assistant usage" card (with the same notice when
suspended); supervisors and admins do not get that card, because the endpoint is for customers only.

The admin **Users page** (`/admin/users`) has an "AI assistant" column for customers: today's messages against the
daily limit, this month's tokens, and "Suspended" when the assistant is off. The page asks for the whole page of
customers with one `summaries` request (not one per row, which would also use up the admin's gateway rate limit). If
the agent service cannot answer, the users list still works and a warning says the usage could not be loaded.

Administrators use the **AI budget page** of the web app: Users (`/admin/users`), then "AI budget" on a customer's
row, which opens `/admin/users/{id}/ai-budget`. It shows the same usage table and the settings form: Active or Suspended, the budget switch, and the seven limits,
each labelled with its default; an empty field means "use the default". Suspending asks for confirmation. The page
only sends the settings; the agent service validates and enforces them. The same endpoints are in Swagger (Agent
Orchestrator, "AI usage and budgets").

`GET /api/v1/agent/usage/me`, bob after one real chat message (5,329 input and 74 output tokens in two model calls, on
the local model at price 0). `used` includes the allowance reserved for messages still being answered:

```json
{
  "customerId": 102,
  "status": "ACTIVE",
  "timeZone": "UTC",
  "dayStartedAt": "2026-12-15T00:00:00Z",
  "monthStartedAt": "2026-12-01T00:00:00Z",
  "currency": "USD",
  "requestsInProgress": 0,
  "limits": [
    {"limitType": "REQUESTS_PER_MINUTE", "limit": 6, "used": 0, "remaining": 6, "enforced": true},
    {"limitType": "REQUESTS_PER_HOUR", "limit": 60, "used": 1, "remaining": 59, "enforced": true},
    {"limitType": "DAILY_REQUESTS", "limit": 100, "used": 1, "remaining": 99, "enforced": true},
    {"limitType": "MONTHLY_REQUESTS", "limit": 1500, "used": 1, "remaining": 1499, "enforced": true},
    {"limitType": "DAILY_TOKENS", "limit": 1000000, "used": 5403, "remaining": 994597, "enforced": true},
    {"limitType": "MONTHLY_TOKENS", "limit": 15000000, "used": 5403, "remaining": 14994597, "enforced": true},
    {"limitType": "MONTHLY_COST", "limit": 20.0, "used": 0.000000, "remaining": 20.000000, "enforced": true}
  ]
}
```

`PUT /api/v1/agent/usage/budgets/101` (limits left out use the defaults):

```json
{"status": "ACTIVE", "budgetEnabled": true, "requestsPerMinute": 3, "dailyTokenLimit": 200000, "monthlyCostLimit": 5.00}
```

Validation: `status` is `ACTIVE` or `SUSPENDED`, `budgetEnabled` is required, limits are positive whole numbers or
null, `monthlyCostLimit` is 0 or more with at most 2 decimals. A wrong value gets 400 `VALIDATION_FAILED`.

A refused chat message (problem details, like every error; `limit`, `used` and `remaining` are absent when
suspended, `currency` is added for the cost limit):

```json
{
  "status": 429,
  "code": "AI_BUDGET_EXCEEDED",
  "detail": "You have reached today's limit of assistant messages (100). It renews at midnight (UTC).",
  "limitType": "DAILY_REQUESTS",
  "limit": 100,
  "used": 100,
  "remaining": 0,
  "correlationId": "4f9c..."
}
```

The streaming chat sends the same refusal as its `error` event: `{"status": 429, "code": "AI_BUDGET_EXCEEDED",
"detail": "...", "correlationId": "..."}`. The web app shows the `detail` text, as for every error.

## Metrics and logs

At `/actuator/prometheus` of the agent service, with no customer, session or conversation ids in the labels:

| Metric | Labels |
|---|---|
| `agent_usage_refusals_total` | `limit_type` |
| `agent_usage_tokens_total` | `provider`, `model`, `purpose`, `usage_type`, `type` (input/output) |
| `agent_usage_cost_total` | `provider`, `model`, `purpose` (only for a cost above 0) |
| `agent_usage_open_reservations` | none: messages being answered now, on every instance (updated by the expiry job) |

Log lines: a refusal (`AI chat request ... of customer ... refused: DAILY_TOKENS reached (limit ..., used ...)`), a
budget change (`AI chat budget of customer ... changed by administrator ...: status=... requestsPerMinute=...`),
expired reservations, and a model without a price. Never a message, a prompt, a token or a key.

## Known limits

* A single message can use more than its reservation (see above); the overage is recorded and stops the next message.
* Estimated tokens are an approximation (another tokenizer, tool definitions not counted). The local model always
  reports its tokens, so estimates only appear for failed calls.
* A model retry inside one call (`spring.ai.retry`) is counted once.
* Policy-search embeddings are not recorded (decision above).
* The admin API accepts any positive customer id; it does not ask the User service whether the user exists.

## Tests

| DRD scenario | Test |
|---|---|
| User within budget; actual token usage returned | `AiUsageIntegrationTest.aMessageWithinTheBudgetIsAnsweredAndItsActualUsageAndCostAreRecorded` |
| Per-minute limit | `...theRequestsPerMinuteLimitRefusesTheNextMessageBeforeTheModelIsCalled` |
| Daily and monthly request limits | `...dailyAndMonthlyRequestLimitsCountEarlierRequests` |
| Daily and monthly token limits | `...tokenLimitsNeedRoomForTheWholeReservation` |
| Monthly cost limit | `...theMonthlyCostLimitNeedsRoomForTheReservedCost` |
| User without custom budget | `...aCustomerWithoutOwnSettingsHasTheDefaultLimits` |
| Different user budgets | `...eachCustomersOwnLimitsApply` |
| Provider does not return usage | `...usageTheProviderDoesNotReportIsEstimatedAndMarkedAsSuch`, `ModelUsageMeterTest` |
| LLM request fails | `...aFailedModelCallSettlesTheReservationWithWhatTheModelUsed`, `...aReservationThatIsNeverSettledIsReleasedAndALateAnswerStillCounts`, `AiUsageServiceTest` |
| Concurrent requests; multiple application instances | `...parallelRequestsOnTwoInstancesCannotGetPastTheLimit` (12 parallel requests through two service instances with separate connections, limit 4: exactly 4 pass) |
| Duplicate callback or retry | `...settlingTheSameRequestTwiceRecordsItsUsageOnce`; the draft in `ReplacementWorkflowIntegrationTest.anAcceptedModelDraftIsFollowedByTheOffersDetailsAndTheInstructions` |
| Internal agent LLM calls | Two model calls per chat message counted (first test above); offer drafts recorded but not charged (`ReplacementWorkflowIntegrationTest`, same test) |
| Unauthorized budget access | `...onlyAdministratorsMaySeeOrChangeBudgetsAndChangesAreValidatedAndAudited`, `...administratorsReadSeveralCustomersUsageInOneRequest` |
| Existing AI chat API | `AgentChatIntegrationTest` unchanged (26 tests); refusal in the stream: `...theStreamingChatReportsARefusalAsAnErrorEvent` |
| Limit rules, order, switches, boundaries | `UsageLimitsTest`, `TokenPricingTest` |

No real model, paid or local, is called by these tests: the model is `ScriptedChatModel`, with made-up prices in the
test configuration so costs are checked too.
