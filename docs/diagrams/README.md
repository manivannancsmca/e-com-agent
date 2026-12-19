# AI chat API flow: hand-drawn diagrams

How the assistant answers a customer, from the message to the answer, in a hand-drawn style. The source is one
draw.io file with 15 pages, [ai-chat-api-flow.drawio](ai-chat-api-flow.drawio); the pictures in
[ai-chat-api-flow/](ai-chat-api-flow/) are exports of its pages.

The diagrams follow the code of 20 December 2026 (system prompt `customer-agent-v4`). The text version is
[05 Agent workflow](../05-agent-workflow.md).

![Page 1: how the AI chat answers a customer](ai-chat-api-flow/01-Overview.png)

## Pages

| Page | Shows | Calls |
|---|---|---|
| [1 Overview](ai-chat-api-flow/01-Overview.png) | The whole chat in 18 steps: browser, gateway, flow control, AI budget, chat memory, the LLM and its tools, answer checks, hand-over to a human, saving, the reply | all |
| [2 listMyOrders](ai-chat-api-flow/02-listMyOrders.png) | The customer's 10 newest orders | order-service |
| [3 getOrderDetails](ai-chat-api-flow/03-getOrderDetails.png) | One order: status, dates, items, payment | order-service |
| [4 getRefundStatus](ai-chat-api-flow/04-getRefundStatus.png) | The refund of each item of an order, with the reasons | order-service |
| [5 checkRefundEligibility](ai-chat-api-flow/05-checkRefundEligibility.png) | Can this item be refunded now? Changes nothing | order-service |
| [6 requestRefund](ai-chat-api-flow/06-requestRefund.png) | Prepares a refund request for the Confirm button | order-service, Redis |
| [7 getMyReplacementProposals](ai-chat-api-flow/07-getMyReplacementProposals.png) | The open replacement offers for a delayed item | agent database |
| [8 chooseReplacementOption](ai-chat-api-flow/08-chooseReplacementOption.png) | Prepares the chosen option for the Confirm button | agent database, Redis |
| [9 requestCancellation](ai-chat-api-flow/09-requestCancellation.png) | Prepares a cancellation for the Confirm button | order-service, Redis |
| [10 requestHumanAgent](ai-chat-api-flow/10-requestHumanAgent.png) | Opens a support case | agent database, Kafka, notification-service |
| [11 searchCompanyPolicy](ai-chat-api-flow/11-searchCompanyPolicy.png) | Policy excerpts for a question (RAG) | policy-service |
| [12 getProductDetails](ai-chat-api-flow/12-getProductDetails.png) | One product: price and stock | inventory-service over MCP |
| [13 searchProducts](ai-chat-api-flow/13-searchProducts.png) | Finds, lists and counts products | inventory-service over MCP |
| [14 listCategories](ai-chat-api-flow/14-listCategories.png) | The product categories | inventory-service over MCP |
| [15 Confirm button](ai-chat-api-flow/15-Confirm-button.png) | What confirming a prepared refund, cancellation or replacement does | ActionService, order-service |

## How to read a page

- Each column is one part of the system; time runs from top to bottom.
- Colours: green is what the customer does and sees, orange the LLM, blue agent-service code, grey another
  microservice, yellow diamonds are checks, purple is stored data, red stops the request or is an error that goes
  back to the LLM. A dashed yellow box is an action prepared for the Confirm button.
- A solid arrow moves the request on; a dashed arrow reads or writes data, or sends an event.
- Every tool page has the same order: the customer's question, the LLM picking the tool, the argument check, the
  call to the service (with the customer's own token), what the service reads, the errors the LLM can get back, the
  result, and the answer the customer sees.

## Open and change the diagrams

- **VS Code:** install the "Draw.io Integration" extension and open `ai-chat-api-flow.drawio`.
- **Browser:** <https://app.diagrams.net>, then File → Open from → Device.
- The pages are the tabs at the bottom.
- The handwriting font (Architects Daughter) comes from Google Fonts. Without internet, draw.io shows a standard font.
- After changing a page, export it again with File → Export as → PNG, under the same file name in
  `ai-chat-api-flow/`, so the pictures on GitHub stay in step with the file.
