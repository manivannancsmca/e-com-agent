# Policy retrieval evaluation

- Date: 2026-12-15
- Embedding model: nomic-embed-text:v1.5
- Documents: general-returns v1.0 (4 chunks), general-returns v2.0 (6 chunks), general-refunds v1.0 (7 chunks), electronics-returns v1.0 (4 chunks), non-returnable-items v1.0 (4 chunks), shipping-policy v1.0 (6 chunks), warranty-policy v1.0 (5 chunks)
- Questions: 39 answerable, 7 off-topic (should return nothing)
- Results per question: top 3; configured: min similarity 0.6, keyword weight 0.25

## Results by search mode

| Mode | Hit@1 | Hit@3 | MRR@3 | Off-topic rejected | Superseded leaks |
|---|---|---|---|---|---|
| HYBRID | 87% | 95% | 0.91 | 86% | 0 |
| VECTOR | 85% | 95% | 0.89 | 86% | 0 |
| KEYWORD | 44% | 82% | 0.60 | n/a (no similarity gate) | 0 |

## HYBRID: effect of the keyword weight (meaning weight = 1)

| Keyword weight | Hit@1 | Hit@3 | MRR@3 |
|---|---|---|---|
| 0.00 | 85% | 95% | 0.89 |
| 0.25 (configured) | 87% | 95% | 0.91 |
| 0.50 | 85% | 95% | 0.89 |
| 0.75 | 77% | 97% | 0.85 |
| 1.00 | 77% | 97% | 0.85 |

## HYBRID: effect of the relevance threshold

| Min similarity | Hit@3 | Off-topic rejected |
|---|---|---|
| 0.40 | 95% | 0% |
| 0.45 | 95% | 0% |
| 0.50 | 95% | 29% |
| 0.55 | 95% | 43% |
| 0.60 (configured) | 95% | 86% |
| 0.65 | 90% | 100% |
| 0.70 | 79% | 100% |

## Similarity of the relevant section vs. the best off-topic match (no threshold)

| | Lowest | Median | Highest |
|---|---|---|---|
| Relevant section of an answerable question | 0.57 | 0.79 | 0.88 |
| Best match of an off-topic question | 0.47 | 0.56 | 0.63 |

## HYBRID results per question

| Id | Question | Filters | Relevant at rank | Top result (similarity) |
|---|---|---|---|---|
| C1 | What is the return policy for electronics? | - | 1 | electronics-returns v1.0 / Condition of returned electronics (0.85) |
| C2 | Can I return my delivered product? | - | 1 | general-returns v2.0 / Return window (0.77) |
| C3 | Am I eligible for a refund? | - | 1 | general-refunds v1.0 / Eligibility (0.78) |
| C4 | Why is my refund pending? | - | 2 | general-refunds v1.0 / Refund status (0.70) |
| R01 | How many days do I have to return an item? | - | 1 | general-returns v2.0 / Return window (0.86) |
| R02 | Can I return headphones I received 20 days ago? | category=electronics | MISSED | general-returns v2.0 / Category exceptions (0.73) |
| R03 | What is the return window for laptops? | - | 1 | electronics-returns v1.0 / Return window for electronics (0.75) |
| R04 | Is the return window counted from the order date or the delivery date? | - | 1 | general-returns v2.0 / Return window (0.85) |
| R05 | Can I return an order that has not been delivered yet? | - | 1 | general-returns v2.0 / Return window (0.84) |
| R06 | Can I still return something 40 days after it arrived? | - | 1 | general-returns v2.0 / Return window (0.82) |
| R07 | In what condition must returned items be? | - | 1 | general-returns v2.0 / Condition of returned items (0.88) |
| R08 | Do I need to wipe my laptop before sending it back? | - | 1 | electronics-returns v1.0 / Condition of returned electronics (0.69) |
| R09 | Can I return just one item from my order? | - | 2 | general-returns v2.0 / Return window (0.73) |
| F01 | How many days do I have to return a book? | category=books | 1 | general-returns v2.0 / Return window (0.78) |
| F02 | How many days do I have to return a laptop? | category=electronics | 1 | electronics-returns v1.0 / Return window for electronics (0.79) |
| F03 | How many days do I have to return a laptop? | - | 1 | electronics-returns v1.0 / Return window for electronics (0.79) |
| N01 | Can I return a gift card? | - | 1 | non-returnable-items v1.0 / Gift cards (0.82) |
| N02 | I opened the software box, can I still return it? | - | 1 | non-returnable-items v1.0 / Opened software (0.79) |
| N03 | Are e-books refundable? | - | 1 | non-returnable-items v1.0 / Digital downloads (0.77) |
| N04 | Can I return software that is still sealed? | - | 1 | non-returnable-items v1.0 / Opened software (0.83) |
| N05 | Can I get my money back for a voucher I bought? | - | 3 | general-refunds v1.0 / Eligibility (0.66) |
| N06 | Can I send back a song I purchased? | - | 1 | non-returnable-items v1.0 / Digital downloads (0.67) |
| M01 | When will I get my money back after a refund? | - | 1 | general-refunds v1.0 / Refund timeline (0.81) |
| M02 | Can the refund be paid to a different card? | - | 1 | general-refunds v1.0 / Currency and payment method (0.79) |
| M03 | Can I get the refund in euros instead of dollars? | - | 1 | general-refunds v1.0 / Currency and payment method (0.76) |
| M04 | Is a refund of 80 dollars approved automatically? | - | 1 | general-refunds v1.0 / Automatic approval and supervisor approval (0.82) |
| M05 | Who has to approve a refund of 150 USD? | - | 1 | general-refunds v1.0 / Automatic approval and supervisor approval (0.83) |
| M06 | Can I get a refund for only part of the price of an item? | - | 1 | general-refunds v1.0 / What can be refunded (0.79) |
| W01 | My laptop stopped working after 3 months, what can I do? | - | 1 | electronics-returns v1.0 / Faulty electronics (0.63) |
| W02 | Does the warranty cover accidental damage? | - | 1 | warranty-policy v1.0 / 2. What is not covered (0.78) |
| W03 | How long is the battery covered? | - | 1 | warranty-policy v1.0 / 2. What is not covered (0.80) |
| W04 | How do I make a warranty claim? | - | 1 | warranty-policy v1.0 / 3. How to make a warranty claim (0.80) |
| W05 | Will a faulty device under warranty be refunded? | - | 1 | warranty-policy v1.0 / 4. Repair or replacement (0.73) |
| W06 | My earbuds arrived broken last week | - | MISSED | - |
| S01 | How long does delivery take? | - | 1 | shipping-policy v1.0 / Delivery time (0.84) |
| S02 | Can I cancel my order? | - | 1 | shipping-policy v1.0 / Order status (0.69) |
| S03 | What happens if an item in my order is out of stock? | - | 1 | shipping-policy v1.0 / Delayed or out-of-stock items (0.77) |
| S04 | If the replacement product is more expensive, do I pay the difference? | - | 1 | shipping-policy v1.0 / Price difference on replacements (0.81) |
| S05 | Do I have to accept a replacement product? | - | 1 | shipping-policy v1.0 / Replacement confirmation (0.76) |
| X01 | What time does your store open on Sundays? | - | none returned (correct) | - |
| X02 | Do you sell pet food? | - | none returned (correct) | - |
| X03 | Can I pay with cryptocurrency? | - | RETURNED 1 | general-refunds v1.0 / Currency and payment method (0.63) |
| X04 | What is the capital of France? | - | none returned (correct) | - |
| X05 | Do you have a loyalty points program? | - | none returned (correct) | - |
| X06 | How do I reset my account password? | - | none returned (correct) | - |
| X07 | Can you recommend a good recipe for pasta? | - | none returned (correct) | - |
