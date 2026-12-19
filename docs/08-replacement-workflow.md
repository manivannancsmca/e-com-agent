# 8. Out-of-stock replacement workflow (BRD Workflow 2)

When an ordered item cannot be shipped on time, the platform offers the customer up to two comparable alternatives.
Nothing changes on the order until the customer chooses an option and confirms it.

Business rules (decided with the product owner):

| Rule | Value | Where it lives |
|---|---|---|
| Which items qualify | Same category, same key specifications, in stock for the quantity, price within ±15 % of the price paid; at most 2, closest price first | Inventory service (`inventory.alternatives.*`) |
| Stock for the options | Held while the offer is open (24 hours + 15 minutes margin), released when it closes | Agent → Inventory reservations |
| Offer validity | 24 hours; then it expires, the holds are released, the order keeps the delayed item | `agent.replacement.validity` |
| Price is higher | The shop absorbs the difference (`ABSORBED`) | Order service |
| Price is lower | The difference is refunded to the customer (`REFUND`) | Order service |
| No alternatives | The customer is still told about the delay (`NO_ALTERNATIVES`, a delay notice) | Agent service |
| Order shipped or cancelled meanwhile | Its open offers close and their holds are released | Agent, from `order.status.changed` |

## Flow

```mermaid
sequenceDiagram
    autonumber
    participant AD as Admin
    participant I as Inventory
    participant K as Kafka
    participant G as Agent
    participant O as Order
    participant N as Notification
    participant C as Customer
    AD->>I: POST /api/v1/inventory/products/{sku}/delays {restock date, reason}
    I->>K: inventory.item.delayed, one per open order line (outbox)
    K->>G: delay event
    G->>O: read the order (service token): owner, status, the line, price paid
    G->>I: GET /products/{sku}/alternatives?price=PAID, quantity=N
    I-->>G: up to 2 alternatives
    G->>I: hold stock for each option (reservation PRP-…-1, PRP-…-2)
    G->>G: draft the offer: the model writes it and code checks it, or a template
    G->>G: save the proposal and mark the event processed (one transaction)
    G->>K: agent.replacement.proposed (outbox)
    K->>N: offer → the customer's inbox
    C->>G: chat: "I'll take option 1"
    G->>G: chooseReplacementOption → prepared action (nothing changed yet)
    G-->>C: AWAITING_CONFIRMATION with a Confirm button
    C->>G: POST /api/v1/agent/actions/{actionId}/confirm
    G->>G: check: own offer, still open, option still held
    G->>O: POST /api/v1/orders/{n}/items/{sku}/replacement (customer's token)
    O->>I: confirm the hold (the old item's reservation becomes REPLACED)
    O->>O: swap the line, refund the difference when cheaper (same key on retry)
    O->>K: agent.replacement.confirmed (outbox)
    G->>I: release the hold of the option not chosen
    K->>N: confirmation → the customer's inbox
```

The price-difference refund is reported inside `agent.replacement.confirmed` (`refundAmount`, `refundStatus`); a
replacement does not publish `order.refunded`. See [04-kafka-events.md](04-kafka-events.md).

## Offer states

```mermaid
stateDiagram-v2
    [*] --> PROPOSED: alternatives found and held
    [*] --> NO_ALTERNATIVES: none qualify (delay notice only)
    PROPOSED --> ACCEPTED: customer confirmed an option, line swapped
    PROPOSED --> EXPIRED: 24 hours passed, holds released
    PROPOSED --> CLOSED: order shipped or cancelled, holds released
    ACCEPTED --> [*]
    EXPIRED --> [*]
    CLOSED --> [*]
    NO_ALTERNATIVES --> [*]
```

Each option's stock hold is `HELD`, then `TAKEN` (chosen and swapped) or `RELEASED`.

On the order side (`order_item_replacements`): `PENDING` (started) → `SWAPPED` (line changed) → `COMPLETED` (price
difference refunded, or none needed). A swap whose refund got no answer stays `SWAPPED` and is finished by the payout
recovery job with the same idempotency key.

## Price difference

| Paid | New item | Adjustment | Effect |
|---|---|---|---|
| 149.00 | 139.00 | `REFUND` | 10.00 × quantity refunded to the customer |
| 149.00 | 159.00 | `ABSORBED` | The customer pays nothing more; the shop absorbs 10.00 × quantity |
| 149.00 | 149.00 | `NONE` | Nothing to settle |

The price paid comes from the order, never from the event or the model. The refund uses the key
`replacement:<order number>:<order item id>`, so repeating the request never refunds twice.

## Safety

* **The model never decides.** It writes the friendly part of the offer and picks tools in the chat. Which items
  qualify, the prices, whether the offer is still open and whether the option is still held are all checked in code.
* **A choice becomes a change only through the customer's confirm call** (BRD FR-3.4: "never accepted solely because
  an LLM interpreted a message as approval"). The backend checks the proposal, its owner and its state again.
* **Offer text check.** A draft written by the model must contain the order number, the original product and every
  option's name and price, may contain only amounts that exist in the proposal, no links, and at most 1200
  characters. Otherwise, or after 60 seconds, a template is used. Code always appends a facts block (reason, expected
  date, each option's price, key specifications and differences) and the confirmation instructions.
* **No duplicates.** The proposal id is derived from delay + order + item; a unique key on (delay, order, item), a
  generated column that allows only one open offer per order line, and the processed-event mark in the same
  transaction make a repeated event harmless. The Order service allows one replacement per order line.
* **Stock is never promised twice.** Options are real reservations in the Inventory service; the chosen one is taken,
  the others are released.

## Try it

```bash
ADMIN=$(curl -s -X POST localhost:8080/api/v1/auth/login -H 'Content-Type: application/json' \
  -d '{"email":"admin@example.com","password":"Password123!"}' | sed -E 's/.*"accessToken":"([^"]+)".*/\1/')
curl -s -X POST localhost:8080/api/v1/inventory/products/SKU-HP-001/delays -H "Authorization: Bearer $ADMIN" \
  -H 'Content-Type: application/json' -d '{"expectedRestockDate":"2030-01-10","reason":"Supplier delay"}'
# alice's open order ORD-1006 has these headphones. After up to a minute:
curl -s localhost:8080/api/v1/agent/replacement-proposals -H "Authorization: Bearer $TOKEN"   # alice's token
```

Then, in the web app's Assistant page as alice: "I'd like option 1 for my delayed headphones", and press Confirm.
`scripts/smoke-test-m4.sh` runs the whole workflow and checks every step.
