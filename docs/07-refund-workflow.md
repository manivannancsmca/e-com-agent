# 7. Refund workflow (BRD Workflow 1)

A customer asks for a refund of one order line, in the web app or through the assistant. The Order service decides
everything: whether the line can be refunded, the amount, and whether a supervisor must approve it. The language model
can only prepare the request; the customer's confirm call submits it.

Business rules (decided with the product owner, sample values):

| Rule | Value | Where it lives |
|---|---|---|
| What is refunded | One order line, its full quantity, for its line total | code |
| Return window | 30 days after delivery in general, 15 days for electronics (the last day still counts) | `refund_rules` table |
| Never refundable | Opened software, gift cards, digital downloads | `refund_rules` table |
| Always a supervisor | Software (only unopened software can be refunded, and a person must check) | `refund_rules.supervisor_review` |
| Automatic approval limit | USD 100.00 per line; a currency without a limit always needs a supervisor | `refund.auto-approval-limits` in `application.yml` |
| Supervisor decision | A rejection is final for that line | code |
| Order status | Derived from its lines (below) | code |

The model never sees or changes these values, and cannot override the limit: it sends only the order number, the SKU
and the customer's reason.

## Flow

```mermaid
flowchart TD
    A["Customer: POST /api/v1/orders/{order}/refunds {sku, reason}<br/>(or the assistant prepares it and the customer confirms)"] --> B{"Order line exists<br/>and belongs to the caller?"}
    B -- no --> X1[404, same as a missing order]
    B -- yes --> C{"Line already has a refund?"}
    C -- yes --> X2["200 with that refund<br/>(idempotent, resumes an interrupted payout)"]
    C -- no --> D{"Refusal rules"}
    D -- "ORDER_NOT_DELIVERED, ORDER_CANCELLED,<br/>NO_CAPTURED_PAYMENT, NON_RETURNABLE_CATEGORY,<br/>RETURN_WINDOW_EXPIRED" --> X3["422 with the reasons<br/>audited as REQUEST_REFUSED"]
    D -- passes --> E["Ask the Policy service which<br/>policy versions are ACTIVE (no transaction open)"]
    E --> F{"Review rules: supervisor needed?"}
    F -- "AMOUNT_ABOVE_AUTO_APPROVAL_LIMIT, NO_AUTO_APPROVAL_LIMIT,<br/>SUPERVISOR_CHECK_REQUIRED, NO_REFUND_RULE, POLICY_UNVERIFIED" --> G["One transaction, order row locked:<br/>refund PENDING_APPROVAL + approval APR-XXXXXXXX<br/>+ outbox refund.approval.requested"]
    F -- no --> H["One transaction, order row locked:<br/>refund APPROVED"]
    G --> S["Supervisor: approve or reject<br/>(SUPERVISOR or ADMIN)"]
    S -- reject --> R["REJECTED, final<br/>+ refund.approval.completed"]
    S -- approve --> H2["APPROVED<br/>+ refund.approval.completed"]
    H --> P[Payout]
    H2 --> P
    P --> P1["Short transaction: PENDING refund_transaction,<br/>refund PROCESSING"]
    P1 --> P2["Payment provider, outside any transaction,<br/>idempotency key refund:ORDER:SKU"]
    P2 -- confirmed --> OK["Short transaction: COMPLETED,<br/>order status recalculated<br/>+ order.refunded"]
    P2 -- declined --> FAIL["FAILED with the provider's reason<br/>(manual follow-up)"]
    P2 -- "no answer" --> WAIT["stays PROCESSING"]
    WAIT --> REC["PayoutRecoveryJob, after 2 minutes:<br/>same call, same key"]
    REC --> P2
```

## States

```mermaid
stateDiagram-v2
    [*] --> APPROVED: within the rules and the limit
    [*] --> PENDING_APPROVAL: needs a supervisor
    PENDING_APPROVAL --> APPROVED: supervisor approves
    PENDING_APPROVAL --> REJECTED: supervisor rejects (final)
    APPROVED --> PROCESSING: payout started
    PROCESSING --> COMPLETED: provider confirmed
    PROCESSING --> FAILED: provider declined
    PROCESSING --> PROCESSING: no answer, retried with the same key
    COMPLETED --> [*]
    REJECTED --> [*]
    FAILED --> [*]
```

**The order's status follows its lines:** `REFUNDED` only when every line has a COMPLETED refund; otherwise
`REFUND_PENDING_APPROVAL` while any line waits for a supervisor; otherwise `DELIVERED`. Each line shows its own refund
status.

## Through the assistant

```mermaid
sequenceDiagram
    participant C as Customer
    participant A as Agent
    participant O as Order service
    participant SV as Supervisor
    C->>A: "Please refund the headphones from ORD-1002, they stopped working"
    A->>O: getOrderDetails, checkRefundEligibility (customer's token)
    O-->>A: ELIGIBLE_NEEDS_SUPERVISOR, 149.00 USD (above the USD 100 limit)
    A->>A: requestRefund → prepared action ACT-… (Redis, 30 min)
    A-->>C: AWAITING_CONFIRMATION: "a supervisor will review it after you confirm"
    C->>A: POST /api/v1/agent/actions/ACT-…/confirm
    A->>O: POST /api/v1/orders/ORD-1002/refunds (customer's token, channel AGENT, X-Agent-Execution-Id)
    O-->>A: PENDING_APPROVAL, APR-…
    O->>O: outbox refund.approval.requested → supervisors' inbox
    A-->>C: "Your refund request APR-… is waiting for a supervisor"
    SV->>O: POST /api/v1/refunds/approvals/APR-…/approve
    O->>O: payout → COMPLETED → order.refunded → customer's inbox
```

The assistant never says a refund was completed before the provider confirmed it: the reply guard replaces such a
claim (see [05-agent-workflow.md](05-agent-workflow.md#guards)).

## Safety of the money

* **The amount is computed by the server** (the line total). Neither the client nor the model sends an amount.
* **One refund per order line** (unique key on `refund_requests.order_item_id`), so a double click or a repeated
  confirm returns the existing refund.
* **The payment provider gets an idempotency key** (`refund:<order>:<sku>`, unique in `refund_transactions`). Asking
  again with the same key returns the provider's first answer instead of paying twice.
* **Payment calls are never retried blindly.** A call without an answer leaves the refund PROCESSING; the payout
  recovery job (every 60 s, for payouts older than `refund.processing-retry-after` = 2 minutes) repeats it with the same
  key. A FAILED payout (the provider declined) is not retried automatically.
* **REFUNDED only after confirmation.** The line and the order change only after the provider confirmed;
  `order.refunded` is published only then, through the outbox.
* **No slow call inside a database transaction.** The Policy service and the payment provider are called between
  short transactions.
* **Automatic approval needs the policy to be in force.** The limits come from the policy `general-refunds` 1.0
  (`refund.approval-policy`); if that version is no longer ACTIVE, every refund goes to a supervisor
  (`POLICY_UNVERIFIED`).

## Audit

Every step is written to `refund_audit_events`: who (user id or `system`), which role, which channel (`API`, `AGENT`,
`SYSTEM`), the agent execution id when the assistant prepared it, the correlation id, and what happened
(`REQUEST_REFUSED`, `REQUESTED_AUTO_APPROVED`, `REQUESTED_NEEDS_APPROVAL`, `APPROVED`, `REJECTED`, `PAYOUT_STARTED`,
`COMPLETED`, ...). Audit entries of the payout recovery job name the actor `SYSTEM`.

## Related flows that also refund money

| Flow | Refund | Idempotency key | Details |
|---|---|---|---|
| Cancellation of a CONFIRMED or PROCESSING order | The full order total, automatically | `cancel:<order number>` | `order_cancellations`, `POST /api/v1/orders/{n}/cancel` |
| Stale order (still CREATED after 15 minutes) | Any charge that was taken | `refund:charge:<order number>` | `StaleOrderCleanupJob`, [M5 report §3.6](milestones/M5-report.md) |
| Replacement with a cheaper item | The price difference | `replacement:<order>:<item id>` | [08-replacement-workflow.md](08-replacement-workflow.md) |

All of them use the same rules: payout outside transactions, recorded before and after, retried only with the same key
by the payout recovery job.
