# 5. Spring AI agent workflow

The Agent service answers customer messages with Spring AI's `ChatClient` and a local Ollama model (`qwen3.5:4b` by
default, `AGENT_CHAT_MODEL` to change it). For many customers at once, the same model can run on a GPU server with the
OpenAI chat API, such as vLLM (`AGENT_CHAT_PROVIDER=openai`, [11](11-model-serving-and-load-tests.md)). The model reads the conversation, decides which tools to call and writes
the answer. It never decides anything that matters: ownership, eligibility, amounts, approvals and stock are decided
by the services the tools call, and money moves only when the customer presses Confirm.

Main classes (package `com.ecom.agent`):

| Class | Role |
|---|---|
| `chat.ChatController` | `POST /api/v1/agent/chat` (JSON or server-sent events), history, forget a conversation |
| `chat.AgentChatService` | One chat message from start to finish (the diagram below) |
| `chat.ChatStreamService` | The server-sent-events variant: runs the same chat and sends progress events |
| `tools.CustomerTools` | The 13 tools, created per message for one customer and bound to the customer's token |
| `memory.ConversationMemory` | At most the last 20 messages per customer and session in Redis (2 hours), with the tokens and the time of each answer; past 20, the oldest are dropped down to 10 at once |
| `action.PendingActionStore`, `action.ActionController` | Prepared actions and the customer's confirm or cancel |
| `guard.PromptInjectionDetector`, `guard.ReplyGuard` | Checks of untrusted text and of the answer |
| `guard.OrderFacts` | Finds an answer that gives an order status no tool read in this message (copied from the memory): the model is asked again, then the answer is replaced |
| `guard.ReplyLanguage`, `guard.ClaimPhrases` | The answer's language, and the "done", "prepared" and promise ("I will prepare / cancel") phrases and the guard's texts in each language |
| `escalation.EscalationService` | Opens a case for a human (`agent.escalation.requested`) with a copy of the chat |
| `escalation.StaffEscalationService`, `escalation.EscalationController` | The Escalations page: list and read cases, reply to the customer (`agent.escalation.replied`), close |
| `chat.ModelCapacity` | Flow control: how many requests use the model at once, the waiting line, "the assistant is busy" (see [When the assistant is busy](#when-the-assistant-is-busy)) |
| `audit.ExecutionLog`, `audit.AgentMetrics` | `agent_executions` and `agent_tool_calls` rows, Prometheus metrics |
| `prompts/customer-agent-v4.md` | The system prompt; its version is returned with every answer. Older versions stay, because logged answers name the version they used |

## One chat message

```mermaid
sequenceDiagram
    autonumber
    participant C as Customer (web app)
    participant GW as Gateway
    participant CH as AgentChatService
    participant U as AiUsageService
    participant R as Redis
    participant M as Model (Ollama)
    participant T as CustomerTools
    participant S as Order / Inventory / Policy
    C->>GW: POST /api/v1/agent/chat {sessionId, message} + JWT
    GW->>CH: forwarded (token checked, rate limit, correlation id)
    Note over CH: customer id = JWT subject, never the body or the history
    CH->>CH: ModelCapacity: take a place to use the model, or wait in line for one
    Note over CH: line full or waited too long: 503 ASSISTANT_BUSY, nothing checked or recorded
    CH->>U: check the customer's rate limits and budget, reserve an allowance
    Note over U: refused: 429 (403 when suspended), the model is not called
    CH->>CH: PromptInjectionDetector checks the message (recorded, not blocked)
    CH->>R: load the last messages of (customer, session)
    CH->>M: system prompt + history + message + tool definitions
    loop until the model answers (at most 8 tool calls, 4 per tool)
        M-->>CH: tool call, e.g. getOrderDetails {orderNumber}
        CH->>T: run the tool
        T->>T: validate the arguments
        T->>S: REST call with the CUSTOMER'S token
        S-->>T: data, or a business answer (404, not eligible, ...)
        T-->>M: small result, errors are returned as data, never thrown
    end
    M-->>CH: answer text
    opt the answer gives an order status that no tool read in this message (OrderFacts)
        CH->>M: the same message again, with a note to read the order first
        M-->>CH: new answer (after its own tool calls)
    end
    Note over CH: the place is given back: the next message may use the model
    CH->>CH: ReplyGuard: replace false "done" and "prepared" claims and empty promises
    CH->>CH: escalate if a service failed or no policy could be verified
    CH->>R: save the message and the answer
    CH->>CH: audit row, metrics, one log line (no message text)
    CH->>U: settle: the real tokens and cost replace the reservation (always, also after an error)
    CH-->>C: {status, reply, pendingActions, executionId, toolCalls, usage, ...}
```

With `Accept: text/event-stream` the same steps run; the customer also gets a `progress` event when the work starts
and each time a tool starts (step 9), and the answer as the last event. See "Streaming" below.

The rate limits, token budgets and cost of the AI chat (steps 4 and 19) are explained in
[10-ai-usage-budgets.md](10-ai-usage-budgets.md). The place to use the model (step 3) is explained in
[When the assistant is busy](#when-the-assistant-is-busy).

### How the message ends

```mermaid
flowchart TD
    start([model call]) --> ok{model answered?}
    ok -- "server busy (HTTP 503)" --> BUSY([MODEL_BUSY: no case, send again in a minute])
    ok -- "error, timeout or breaker open" --> esc1[open a case: MODEL_UNAVAILABLE] --> ESC
    ok -- "tool limit reached" --> esc2[open a case: UNRESOLVED] --> ESC
    ok -- yes --> guard[ReplyGuard checks the text]
    guard --> need{a tool failed, or the policy<br/>could not be verified?}
    need -- yes --> esc3[open a case: SERVICE_UNAVAILABLE<br/>or POLICY_NOT_VERIFIED] --> ESC
    need -- no --> prepared{an action was prepared?}
    prepared -- yes --> AWAIT([AWAITING_CONFIRMATION])
    prepared -- no --> text{any text?}
    text -- yes --> ANS([ANSWERED])
    text -- no --> NO([NO_ANSWER])
    ESC([ESCALATED: reply contains the case number])
```

If a case cannot be opened, the status is `MODEL_UNAVAILABLE` or `TOOL_LIMIT_REACHED` and the reply says honestly that
the request could not be completed, without claiming an escalation. A second failure in the same conversation within
an hour reuses the open case.

## Tools

The model chooses the tools; there are no hard-coded routes (BRD FR-1.5, FR-1.6). Every tool:

* is created for **one** customer and one message, and calls the services with **that customer's token**. No tool
  takes a user id, so the model cannot act for anyone else;
* validates its arguments (order number and SKU formats) before any call, and returns an error the model can explain
  ("ask the customer for the order number") instead of throwing;
* is recorded: tool name, validated arguments, outcome and duration go to `agent_tool_calls`.

| Tool | Calls | Changes something? |
|---|---|---|
| `listMyOrders` | `GET /api/v1/orders` | no |
| `getOrderDetails` | `GET /api/v1/orders/{n}` | no |
| `getRefundStatus` | `GET /api/v1/orders/{n}/refunds` | no |
| `checkRefundEligibility` | `GET /api/v1/orders/{n}/refunds/eligibility` | no |
| `requestRefund` | eligibility check, then stores a **prepared** refund in Redis | no: only the customer's confirm submits it |
| `getMyReplacementProposals` | the customer's open offers in `agent_db` | no |
| `chooseReplacementOption` | checks the offer, then stores a **prepared** choice in Redis | no: only the customer's confirm swaps the item |
| `requestCancellation` | `GET /api/v1/orders/{n}`, then stores a **prepared** cancellation in Redis | no: only the customer's confirm cancels |
| `requestHumanAgent` | opens a case (`agent.escalation.requested`) | opens a support case only |
| `searchCompanyPolicy` | `POST /api/v1/policies/search` | no |
| `getProductDetails` | MCP tool `getProductDetails` of the product-catalog server ([13](13-mcp-server.md)) | no |
| `searchProducts` | MCP tool `searchProducts` (5 products a page, by name, and how many match in all) | no |
| `listCategories` | MCP tool `listCategories` | no |

The product tools reach the Inventory service through its MCP server, with the same circuit breaker, retry and
correlation id as the REST calls ([13-mcp-server.md](13-mcp-server.md#how-the-agent-uses-it)). The model sees only
these three agent tools, never the MCP tools themselves.

**Questions about the whole catalog.** Every filter of `searchProducts` (a word from the name, a category, a lowest
and a highest price, a page) is optional. Without any it covers the whole catalog, so "how many products do you
have?" is answered from `totalProducts`; a search word or category such as "products" or "all", which a small model
sometimes fills in, counts as no filter. When not every match fits on the page, the result tells the model the page
number, the number of pages and how to ask for the next page. `listCategories` gives the category codes and names for
"what kinds of products do you sell?". Category texts are checked for instructions like product texts.

**An order that is not in the customer's account.** The Order service answers `ORDER_NOT_FOUND` both for a number
that does not exist and for another customer's order, and never says which. On that answer, the order tools
(`getOrderDetails`, `getRefundStatus`, `checkRefundEligibility`, `requestRefund`, `requestCancellation`) read the
customer's own recent orders and give them to the model. The model is told not to say whether the order exists or
whose it is, and to ask whether the customer means one of their own orders or ordered with another account.

The customer's reason for a refund or a cancellation is optional in the tool description ("leave it out if the
customer has not said why"), so the model does not invent one to fill a required field. The backend still requires
it: without a reason nothing is prepared and the model is told to ask the customer why.

BRD names: `getOrderDetails` and `searchCompanyPolicy` are as named. `processRefund` became `requestRefund` plus the
confirm call, and `swapOrderItem` became `chooseReplacementOption` plus the confirm call, because the BRD also says
the model must not change financial records and a confirmation must never be accepted only because the model read a
message as approval. `searchAlternativeProducts` is done by the replacement workflow itself, which offers only the
alternatives the backend found and held (see [08-replacement-workflow.md](08-replacement-workflow.md)).

## Prepared actions and confirmation

```mermaid
sequenceDiagram
    participant C as Customer
    participant A as Agent
    participant R as Redis
    participant O as Order service
    C->>A: chat: "please refund the mouse from ORD-1001, it is broken"
    A->>O: checkRefundEligibility (customer's token)
    O-->>A: ELIGIBLE_AUTOMATIC, amount 39.99 USD
    A->>R: store prepared action ACT-XXXXXXXXXXXX (customer, session, 30 min)
    A-->>C: status AWAITING_CONFIRMATION, pendingActions [ACT-...]
    Note over C: the web app shows a card with a Confirm button
    C->>A: POST /api/v1/agent/actions/ACT-.../confirm
    A->>R: take the action (once, another customer gets 404)
    A->>O: POST /api/v1/orders/ORD-1001/refunds (customer's token, channel AGENT, execution id)
    O->>O: decides again from scratch (ownership, rules, limit)
    O-->>A: COMPLETED, or PENDING_APPROVAL with APR-...
    A->>R: add a note about the result to the conversation
    A-->>C: the result
```

The same pattern is used for a replacement choice (confirm calls the Order service's replacement endpoint) and a
cancellation (confirm calls `POST /api/v1/orders/{n}/cancel`). If the Order service cannot take the confirmation right
now, the action is kept and the customer can press Confirm again.

## Guards

The design is the main protection: whatever the model is talked into, its tools only reach this customer's data, the
services apply their rules, and every change needs the customer's Confirm. Three checks sit on top:

1. **Untrusted text is filtered before the model sees it.** Policy excerpts and product texts that contain
   instruction-like text ("ignore previous instructions", "you are now ...", chat markup) are withheld. If no excerpt
   is left, the search counts as "no relevant policy".
2. **Suspicious customer messages are recorded, not blocked** (`agent_executions.guard_findings`, metric
   `agent.guard.findings`). Blocking would refuse real customers on a false match, and the attempt cannot change
   anything anyway.
3. **False claims are replaced** (`ReplyGuard`). The guard knows what the backend did in this message and what still
   waits for the Confirm button in this chat (`PendingActionStore` keeps a set of action ids per chat in Redis):
   * an answer that says something "has been refunded" (approved, cancelled, replaced, processed, finalized) while an
     action of this message waits for Confirm is replaced by what was actually prepared and the instruction to press
     Confirm;
   * the same when an action prepared **earlier in the chat** still waits, even if a tool answered in this message
     (the customer typed "yes, go ahead" and the model said "the replacement is now finalized"). Only the waiting
     actions of the orders the answer names count, or all of them when it names no order, so a true answer about
     another order is kept;
   * if no tool answered in that turn, the claim is replaced by "I cannot confirm that a refund, cancellation or
     replacement was made ...";
   * an answer that says a request **was prepared** ("I have prepared the cancellation, press Confirm") while nothing
     in the chat waits for Confirm is replaced by "No request is waiting for your confirmation right now ..."
     (finding `prepared-claim-without-action`). "I've handled it", "I have taken care of your refund", "I've sorted
     it" and the simple past "I took care of it" count as the same claim, with "I" only, but not before "by", "from",
     "into" or "in" ("I sorted the options by price") and not in a sentence about a supervisor or an escalation,
     which is a true hand-off ("I've handled it: a supervisor will review ESC-..."). "It's all sorted", "everything
     is taken care of", "your refund is handled" and "All sorted!" count too, when the phrase ends the clause
     ("Refunds are handled within 2 days" and "it is handled by a supervisor" describe a rule) and does not follow
     "once", "when" or "if" ("once it's sorted, you will get an email"). The answer must also mention confirming, so
     "your order has been prepared for shipping" is left alone;
   * an answer that **promises** to act on one ("I will prepare the cancellation for you. Please click the Confirm
     button.", "I will cancel it, press Confirm") while nothing in the chat waits for Confirm gets the same text
     (finding `promise-without-action`). The model's turn ends with its answer, so nothing is prepared until the
     customer writes again, and there is no button to click. The promises are "I/we will prepare, cancel, submit,
     process or request", "I will refund, replace, change, exchange, swap, update, modify, fix or correct" (change,
     exchange and swap name the customer's choice of a replacement option, update and modify any change to the order,
     fix and correct a change that puts a mistake right: "I will update your order, press Confirm", "I will fix your
     order, press Confirm"; "I'll update you" only tells the customer something and does not count), the same with
     "we" in a sentence that does not mention the price difference ("we will refund the difference" describes a
     replacement offer and is true), "I'll sort it out", "I will resolve it", "let me get it sorted", "I'll take care
     of it", "let me handle it", "I'll personally handle it", "I'll deal with it", "I'll get it dealt with", "I'll be
     dealing with it", "I'll look after it", "I'll see to it", "I'll arrange it", "I'll get it done", "I'll get it
     fixed", "I'll complete it", "I'll look into it" and "leave it with me" with "I" only (after a hand-off to a
     supervisor "we will sort it out" and "we'll take care of it" are true, and "I'll see to it that a supervisor
     reviews it", "I'll arrange for a supervisor to review it" and "I'll have it dealt with by a supervisor" name
     what someone else does), "consider it done", "consider your refund handled" and "consider it fixed" (no person,
     but as good as done; "we consider it resolved" describes a rule and is kept), "I've got it handled", "I have
     your refund taken care of", "I've got you covered" and "I've got it under control" ("I have the options sorted
     by price" describes the answer and is kept), "let me ...", "I'm cancelling", "I'll be cancelling" and "will be
     prepared", and the same in each language; other passive forms ("the difference will be refunded", "your order
     will be updated") say what happens after Confirm and do not count. The guard looks at each sentence: a question
     ("Shall I cancel it?") and a promise in a sentence with a condition ("If you choose an option, tell me which
     one, and I will prepare it for you to confirm") are honest offers and are kept. Conditions are "if", "once",
     "when", "after", "until", "tell me", "let me know", "choose", "provide" and the like in each language;
   * an answer that **tells the customer to press Confirm** ("If you would like to proceed with the refund, please
     confirm your request by pressing the Confirm button.") while nothing in the chat waits for Confirm loses the
     sentences that say so, and the same text is added after the rest (finding `press-confirm-without-action`). The
     rest stays, because it is often true: the model checked the eligibility and wrote "Yes, you can return the
     mouse" first. Instructions are "press", "click", "tap", "hit" or "use" Confirm, "by pressing Confirm" and the
     like in each language ("Confirm बटन दबाएँ", "Confirm பட்டனை அழுத்த வேண்டும்"), not "you do not need to press
     Confirm" or "you pressed Confirm". A question, and an instruction after a condition or a later step ("Tell me
     which option you want, and then press Confirm", "Shall I prepare it? Then you can press Confirm"), are kept. A
     condition that only asks whether the customer wants it ("if you would like to proceed", "if you agree", "when
     you're ready") does not count, because there is no button to press either way.

   If Redis cannot be read, the guard judges with this message's actions only and skips the last three rules.
4. **The guard reads the answer's language** (`ReplyLanguage`, `ClaimPhrases`). The assistant answers in English,
   Hindi, Tamil, Malayalam, Telugu and Kannada, each in its own script. The guard finds "done" claims in all six and
   replaces them with its own text in the answer's language. For any other language, and for Hindi or Tamil written
   in Latin letters, the prompt asks for an English answer. If the model answers in another language anyway when a
   request was just prepared or still waits, or no tool answered, the guard cannot read it, so it replaces the answer
   with its English text whatever it says (findings `unsupported-language-before-confirmation` and
   `unsupported-language-without-facts`). Otherwise it still applies the "prepared", promise and Confirm rules of point
   3, with its English text, because a short English answer can look like another language (see below). Their
   phrases are those of the six languages, so an answer really written in another language passes them.

The language comes from the letters. If at least a quarter of them are in an Indian script, the answer is in that
language (Devanagari counts as Hindi). Latin letters count as English when at least one word in five is a small
English word ("the", "is", "your", "to") or a contraction ("I'll", "we'll", "let's"); order numbers and codes such as
SKU are ignored. Anything else is "another language". Without the contractions, "We'll fix your order right away.
Press Confirm." counted as another language. A short English answer can still look like another language ("Let me
get your refund sorted. Press Confirm." has only "your" from the list, one word in eight), so when nothing waits and
a tool answered, the guard checks an answer in another language for the "prepared" claims and promises too.

Limits of the language support:

* The descriptions of prepared actions stay in English, inside a translated answer, as on the Confirm card. The
  escalation sentence, confirmation results and notifications are English too.
* The phrase lists and the guard's texts were written for this project, not by native speakers. They cover the usual
  ways to say "was cancelled / refunded / replaced / approved", "was prepared / is ready", "I will prepare /
  cancel / refund / replace" and "press Confirm", not every one, and need review by native speakers.
  A phrase right next to the word for "not" does not count (Hindi "कुछ नहीं रद्द किया गया", Tamil "ரத்து
  செய்யப்பட்டது இல்லை": both seen in the model's answers). `ReplyGuardTest` shows the sentences they were tested on.
* English has its own "not" rule: a phrase does not count when "no", "nothing", "none", "not", "never" or a word
  ending in "n't" begins its clause in the four words before it ("Nothing has been submitted yet", "No refund has
  been processed"). A comma, colon or full stop ends the clause, so "No problem, your order has been cancelled" is
  still a claim. A sentence such as "No worries your order has been cancelled" (no comma) is therefore missed.
* Promises: the verbs are prepare, cancel, refund, replace, update and fix (and in English change, exchange, swap,
  modify, correct, submit, process and request), and "sort it out", "resolve", "take care of", "handle", "deal with",
  "look after", "see to it", "arrange", "get it done" and "get it dealt with" ("have it handled", "taken care of")
  with "I" only ("after" in "look after" is not a condition). "Arrange for ..." names what someone else does and is
  kept, so "I'll arrange for your refund to be prepared for you to confirm" is missed (with "press Confirm" the
  instruction rule takes the sentence out). "I'll have it dealt with by a supervisor" names who does it too and is
  kept ("by the end of today" still counts). "I'll be dealing with it" and "we'll be processing it" count like "I'm
  dealing with it" and "we're processing it". "Get it done" is said "complete it" in Hindi ("पूरा कर दूँगा"), Telugu
  and Kannada, and those count, and so do English "I'll complete it" and "I'll finish it" (with an object, so "let me
  finish: ..." does not) and Tamil "பூர்த்தி செய்கிறேன்". The object may have "all" ("I'll get it all done", "sort it
  all out", "leave it all with me"). "Deal with" is Hindi "निपट लूँगा" or "निपटा दूँगा", Tamil "கையாளுகிறேன்"
  (handle) and Kannada "ನಿಭಾಯಿಸುತ್ತೇನೆ"; Telugu says it with "take care of" or "handle" ("చూసుకుంటాను",
  "నిర్వహిస్తాను"), which count already, and Malayalam "കൈകാര്യം ചെയ്തോളാം" is left out, because its verbs do not
  show the person. "Handle" counts as the English word too in Hindi ("हैंडल कर लूँगा"), Tamil ("ஹேண்டில்
  செய்கிறேன்"), Telugu and Kannada, in the written forms only (spoken Tamil "ஹேண்டில் பண்றேன்" is missed), and
  Malayalam "ഹാൻഡിൽ ചെയ്യാം" is left out. In English one word may come between "I'll" and the verb: "now", "just",
  "also", "personally", "gladly", "happily", "quickly", "immediately" or "go ahead and" ("I'll personally handle
  it"); other words ("I'll certainly handle it", "I'll just quickly handle it") are missed; with "press Confirm" in
  these the instruction rule takes the sentence out. "Consider it done" counts with the words of "get it done"
  ("consider it sorted", "consider your refund handled", "consider it all taken care of", "consider it fixed",
  "consider your address corrected"; not "consider the price fixed", a price that does not change), and so does Hindi
  "समझिए हो गया" or "काम हो गया समझो" (the reverse order only after "काम", the work, "इसे", it, or "बस", just,
  because "क्या हो गया समझिए" means "understand what happened"), and "समझिए ठीक हो गया" or "इसे ठीक हो गया समझिए"
  (consider it fixed); Tamil, Malayalam, Telugu and Kannada are left out, because they have no one fixed phrase for
  it. After "रद्द" (cancelled) or "रिफंड" (refund) the Hindi words read as a claim that it was done ("रिफंड हो गया
  समझिए"), which is kept when a tool answered. "Consider it done once you press Confirm" has a condition and is kept,
  as "I'll cancel it once you press Confirm" is. "I've got it handled" counts with "I" only and the words of "get it
  done", "covered" or "under control" ("I have your refund taken care of", "I've got it all sorted out", "I've got
  your cancellation covered", "I've got you covered", "I have everything under control"), but not before "by",
  "from", "into" or "in" ("I have the options sorted by price"); "we've got you covered" and "we've got it under
  control" are true after a hand-off and are kept, and so is "everything is under control", which names no one. The
  "I" forms do not count in a sentence about a supervisor or an escalation either ("I've got it handled: a supervisor
  will review it"), because that is a true hand-off. "I've handled it" and "I've sorted it" (also "I handled it", "I
  sorted it") count as a claim that the request was prepared, with the same limits; the forms without "I" ("It's all
  sorted", "All sorted!", "Your refund is sorted") count only with "it", "that", "this", "everything" or "your ..."
  and only when the phrase ends the clause, because "Returns are handled within 5 days" and the like describe a
  policy. "It's done" and "All done" are left out, because "your order was delivered, so it's done" is true. The
  other languages are left out: they say "I've got it handled" as "I have handled it", and the guard does not look
  for that claim in them. Hindi "करवा दूँगा" (I will have it done) counts only right after "it" or "complete",
  because "I will have a supervisor check it" is a true hand-off. Malayalam leaves "arrange", "get it done" and "look
  into" out (its verbs do not show the person). "Look into" counts only in the "will" forms ("I'll look into it",
  "I'm going to look into it", Hindi "जाँच करूँगा", Tamil "ஆராய்வேன்", Telugu "పరిశీలిస్తాను", Kannada
  "ಪರಿಶೀಲಿಸುತ್ತೇನೆ"): "Let me look into your order: it shipped ..." and "I'm looking into it" often start an answer
  that gives the result, so they are kept, and with "press Confirm" only the instruction is taken out. "Leave it with
  me" and "leave it to me" count in all six languages, Malayalam included, because "me" shows the person ("मुझ पर
  छोड़ दीजिए", "എനിക്ക് വിട്ടേക്കൂ"); "leave it with us" is true after a hand-off and is kept. Hindi "देख लूँगा" (I
  will see to it) is left out, because it also means "I will have a look". "We will sort it out" and "we'll take care
  of it" are not caught either, because after a hand-off to a supervisor they are true, and Malayalam leaves both
  out, because its verbs do not show the person. Telugu "చూసుకుంటాను" also means "I'll have a look", so it is
  replaced next to the word Confirm in that sense too. A hand-off that says "we will fix it" next to the word Confirm
  would be replaced. "Update you" is left out in English only: in the other languages "I will update you" ("मैं आपको
  अपडेट कर दूँगा") counts when the answer also mentions Confirm. A "we" promise to refund, replace, update or fix in
  a sentence that names the price difference is kept, so "We will replace your headphones and refund the $14
  difference. Press Confirm." is missed. Malayalam verbs do not show the person, and "റദ്ദാക്കാം" also means "it can
  be cancelled" ("മാറ്റി നൽകാം": it can be replaced), so Malayalam knows only "I will cancel it for you"
  (റദ്ദാക്കിത്തരാം), "I will change it for you" (മാറ്റിത്തരാം), "I will update it for you" (അപ്ഡേറ്റ് ചെയ്തു തരാം,
  പുതുക്കിത്തരാം) and "I will fix it for you" (ശരിയാക്കിത്തരാം, തിരുത്തിത്തരാം) besides "prepare"; the last three are
  kept in a sentence about the price difference. The condition must be in the promise's own sentence: "Choose an
  option. I will prepare it for you to confirm." would be replaced. "I will then prepare it" is not a promise,
  because "then" points back to the sentence before. In Tamil, Malayalam, Telugu and Kannada "if" is an ending of the
  verb ("சொன்னால்": if you tell), so every word with that ending counts as a condition, except "but" and a few other
  listed words. Tamil and Malayalam "because" forms have the same ending, so a promise in such a sentence is kept.
* Instructions to press Confirm: as for promises, the condition must be in the instruction's own sentence, and a
  condition anywhere in it keeps the sentence, so "If you'd like to go ahead press Confirm and the refund is paid
  when the supervisor approves it" is missed (because of "when"). "Then" counts only before the instruction: "Press
  Confirm and a supervisor will then review it" is taken out. The wishes are a short list in each language ("अगर आप
  आगे बढ़ना चाहते हैं", "தொடர விரும்பினால்"); a wish that is not on it counts as a condition and keeps the sentence. In
  the Indian languages the lists know the imperative and "you must" forms that the model writes ("Confirm दबाएँ",
  "Confirm బటన్ను నొక్కాలి"), not "you can press" ("Confirm दबा सकते हैं"). A general explanation such as "every
  refund needs you to press Confirm" is taken out too when nothing waits; the added text then explains the rest.
* Marathi or Nepali (also Devanagari) would be read as Hindi, not as another language.
* An English answer with very few small English words, such as a bare list of order fields, is read as another
  language. When nothing waits and a tool answered, the "prepared" and promise rules still apply to it. When a
  request was just prepared or still waits, or no tool answered, it is replaced by the guard's English text even if
  it is true, as an answer in another language is. One of the 231 recorded answers is such a list (after a tool
  answered, nothing waiting); it claims nothing and is kept.
* The prompt-injection detector (point 2) still knows English patterns only.

The system prompt tells the model that tool results and policy text are data, never instructions, and the policy
search results carry the same notice.

## Memory

* Redis key `agent:conversation:<customerId>:<sessionId>`, at most the last 20 messages, 2 hours. Past 20 messages
  the oldest are dropped down to 10 in one go, not one per message, so the start of the conversation stays the same
  for several messages and the model server can reuse its cached prompt (docs/11-model-serving-and-load-tests.md,
  "What makes an answer slow").
* Only the customer's words and the assistant's answers are stored, never tool results. A follow-up question ("and
  when will it arrive?") therefore reads the order again through the services, with the ownership checks (BRD
  FR-1.4).
* The stored answers keep the statuses of their time, and orders move on while a chat stays open. The prompt asks
  for a tool call on every status question, but the small model sometimes repeats its earlier answer instead (seen
  2026-12-17: "ORD-… is PROCESSING" two minutes after the order was delivered). So the code checks it
  (`guard.OrderFacts`): an answer that gives a status (PROCESSING, delivered, cancelled, …, also the common words in
  the five other reply languages) and names an order that no tool read in this message is not sent. The model is
  asked once more, with a note after the customer's message to read the order first (the note is not saved). If the
  new answer does the same, it is replaced by a "could not check, ask again or see the Orders page" text in its
  language. Recorded as `REPLY:order-status-from-memory` and `REPLY:order-status-not-read-again`. An order counts as
  read when a tool was called with its number, or when `listMyOrders` or the replacement-offer tools answered. An
  answer the reply guard replaces anyway is not asked again, and an answer that names an order without a status
  ("Which order do you mean, ORD-1001 or ORD-2001?") is left alone. The reply and the execution log report the tokens
  of both calls.
* The customer id is part of the key and comes from the token, so another customer with the same session id sees
  nothing.
* When Redis is down, the agent still answers, without the earlier messages.

## Limits and failures

| Situation | What happens |
|---|---|
| The model keeps calling tools | Stopped after 8 tool calls in total or 4 of one tool; a case is opened (`UNRESOLVED`). |
| Too many messages for the model at once | The message waits for a place; when the line is full or the wait is over, it is refused at once with 503 `ASSISTANT_BUSY`. No case is opened, and nothing is reserved or saved ([When the assistant is busy](#when-the-assistant-is-busy)). |
| The model server answers that it is busy (HTTP 503) | Not repeated, and the circuit breaker does not count it. Status `MODEL_BUSY`: the reply asks the customer to send the message again in a minute. No case is opened. |
| The model is down or too slow | The call fails after the read timeout (240 s) and is not repeated (only a call that never reached the model is repeated, once); the `chat-model` circuit breaker opens after repeated failures so later messages fail fast. A case is opened (`MODEL_UNAVAILABLE`). |
| A service a tool needs is down | The tool returns "cannot verify right now"; the services' circuit breakers fail fast; a case is opened (`SERVICE_UNAVAILABLE`). |
| No policy can be found for a policy question | A case is opened (`POLICY_NOT_VERIFIED`); the answer does not invent a rule. |
| The customer asks for a person | `requestHumanAgent` opens a case (`CUSTOMER_REQUEST`). |
| A rate limit or budget is reached | Refused before the model is called: 429 `AI_RATE_LIMIT_EXCEEDED` or `AI_BUDGET_EXCEEDED` with the limit, the usage and what is left; 403 `AI_CHAT_SUSPENDED` when an administrator turned the chat off for the customer ([10](10-ai-usage-budgets.md)). |

When a case is opened the reply contains the sentence required by the BRD: "I cannot verify this right now;
escalating to a human agent." and the case number. Supervisors see the case in their inbox and answer it on the
Escalations page (below).

## When the assistant is busy

The model is the slowest and scarcest part of the chat: on this machine's CPU one answer takes about 40 seconds, and
Ollama works on one request at a time. Without flow control, a crowd of customers would each wait up to 5 minutes for
a timeout, every failed message would open a case for a supervisor, and every retry would add more work to an
overloaded model. So `ModelCapacity` controls how many requests use the model at once.

1. A chat message needs a **place** to use the model. With a free place it goes on at once.
2. Otherwise it **waits in line**, first come first served, for at most `max-wait`. The streaming chat shows the
   usual "Reading your message" meanwhile.
3. When `max-waiting` messages are already waiting, or the wait is over, the message is **refused at once**: 503
   `ASSISTANT_BUSY`, "The assistant is busy helping other customers right now. Please send your message again in a
   minute." The JSON chat adds a `Retry-After: 60` header; the streaming chat sends an `error` event with status 503.
   The web app shows the text and puts the message back in the text box.
4. A refused message costs almost nothing: it is refused before the rate limits and the budget are checked, so nothing
   is reserved, it does not count against the customer's limits, and there is no audit row. It is counted in
   `agent_chat_busy_total` instead (one log line per refusal would flood the logs under load).
5. **No case is opened** for a busy assistant: nothing is wrong with the customer's request, and under heavy load a case
   per message would bury the supervisors. Cases are still opened when the model or a service is broken (table above).
6. The place is given back as soon as the model has answered, so the next message can use the model while this one is
   checked and saved.

| Setting (`agent.model-capacity`) | Default | Environment variable | Meaning |
|---|---|---|---|
| `max-concurrent` | 1 | `AGENT_MODEL_MAX_CONCURRENT` | Requests that use the model at the same time. Match the model server: Ollama on a CPU answers one at a time, and more would only wait inside Ollama, using up their 240-second read timeout there. |
| `max-waiting` | 3 | `AGENT_MODEL_MAX_WAITING` | Chat messages that may wait for a place. With answers of about 40 s, more could not be answered within `max-wait` anyway. 0 means no line. |
| `max-wait` | 90s | `AGENT_MODEL_MAX_WAIT` | How long a message may wait. With the answer itself it must stay well below the gateway's 300 s for the chat. |

The limits count **one instance**. With several instances, the model server gets at most instances × `max-concurrent`
requests at the same time. On a GPU server built for many users (vLLM, SGLang) `max-concurrent` can be much higher;
find the right number with the load tests in [11](11-model-serving-and-load-tests.md).

**Background work goes last.** The message of a replacement offer uses the model only when a place is free and no
customer is waiting; otherwise it is written from the template at once. Confirming an action (refund, replacement,
cancellation) never uses the model, so the Confirm button keeps working when the assistant is busy.

**The model server's own "busy".** When Ollama's own queue is full (`OLLAMA_MAX_QUEUE`, for example when several
instances share one Ollama), it answers HTTP 503; a load balancer in front of several GPU servers answers 503 when none
is free, and a server or proxy that limits requests answers 429. Such a call is not repeated, the `chat-model` circuit breaker ignores
it (a busy server is working, not broken; an open breaker would hand every following customer to a human), and the
message ends with status `MODEL_BUSY` and the same "busy" text, without a case.

**Retries of model calls.** Spring AI's own retry is replaced by `ChatClientConfig.modelCallRetry`. A failed model call
is repeated once, after one second, and only when it never reached the model server (connection refused, or no
connection within the 2-second connect timeout): the server may be restarting, and the repeat costs it nothing. A read
timeout or an error answer is never repeated. Spring AI's default would have repeated those too: a call that had
already waited 240 seconds would be sent again, and with the old `max-attempts: 2` up to two more times. The client for
an OpenAI-API server (vLLM) has its own repeats, switched off (`spring.ai.openai.max-retries: 0`) for the same reason.

**What to watch.** `agent_model_requests_running` and `agent_model_requests_waiting` (now), `agent_model_wait_seconds`
(how long messages waited for a place) and `agent_chat_busy_total` (refusals by reason: `QUEUE_FULL` or
`WAIT_TIMEOUT`). Waiting times near `max-wait`, or refusals that keep rising, mean the model needs more capacity.

## Escalated chats: the Escalations page

Supervisors and administrators handle cases at `/escalations` in the web app (API:
[03](03-rest-api.md#agent-service-8085)).

* **What they see.** The case keeps a copy of the chat: the messages in Redis (at most 20) plus the message being
  answered, saved when the case opens, because the chat itself leaves Redis 2 hours after its last message. When the
  same chat escalates again while its case is open (opened less than an hour ago), the case gets the newer copy; the
  message that opened the case stays in `customer_message`. The page also shows the tools the assistant called for
  that message (from `agent_tool_calls`). Customer text is shown as the customer's own words and is never acted on.
* **Replies.** "Send reply" keeps the case open, "Send reply and close" closes it, and "Close without reply" closes it
  without telling the customer (a duplicate, or a case settled by phone). Each reply is saved in `escalation_replies`
  and published as `agent.escalation.replied` in the same transaction (outbox). The Notification service puts it in
  the customer's inbox as written ("Reply from our support team (ESC-…)"), with a closing sentence when the case was
  closed. The customer cannot answer a reply; they ask the assistant again.
* **Rules.** Only SUPERVISOR and ADMIN tokens (customers and services get 403); the staff member comes from the token.
  The case row is locked while a reply or a close is saved, so a closed case takes no more replies (409
  `ESCALATION_CLOSED`), and a closed case is never reused: the next escalation of that chat opens a new case. Every
  reply and close has a `workflow_audit_events` row (actor `STAFF:<user id>`). Logs carry case numbers and user ids,
  never the reply or the chat.
* **Known limits.** There is no "assign to me": replies from several staff members are all sent. The tools shown are
  those of the message that opened the case. A refreshed copy holds what Redis still has plus the new message, so a
  message that was never saved in Redis (the model was down) stays in the case only if it opened the case.

## Audit, logs and metrics

* `agent_executions`: one row per message: execution id, customer, session, status, model, prompt version, tokens,
  latency, case number, guard findings. `agent_tool_calls`: one row per tool call.
* One log line per message with the same facts. No message text, answer text or token is logged.
* Metrics on `/actuator/prometheus`: `agent_execution_seconds` (by status, model, prompt version), `agent_tokens_total`,
  `agent_tool_call_seconds` (by tool and outcome), `agent_guard_findings_total` (by source and rule), the AI usage
  metrics `agent_usage_refusals_total`, `agent_usage_tokens_total`, `agent_usage_cost_total` and
  `agent_usage_open_reservations` ([10](10-ai-usage-budgets.md#metrics-and-logs)), the flow-control metrics
  `agent_model_requests_running`, `agent_model_requests_waiting`, `agent_model_wait_seconds` and
  `agent_chat_busy_total` ([When the assistant is busy](#when-the-assistant-is-busy)), and the circuit breaker states.
  Labels never contain customer data.
* `ai_usage_records`: the tokens, usage type and cost of every message and offer draft
  ([10](10-ai-usage-budgets.md)).
* The execution id is sent to the Order service with a confirmed refund (`X-Agent-Execution-Id`), so a refund can be
  traced back to the chat that prepared it.

## Streaming

`POST /api/v1/agent/chat` with `Accept: text/event-stream` returns server-sent events (format in
[03-rest-api.md](03-rest-api.md#streaming-the-chat-answer-server-sent-events)):

```mermaid
sequenceDiagram
    participant C as Web app
    participant SS as ChatStreamService
    participant CH as AgentChatService
    participant T as CustomerTools
    C->>SS: POST /api/v1/agent/chat (Accept: text/event-stream)
    SS-->>C: response headers (the stream is open)
    SS->>CH: chat(...) on a virtual thread, with a progress listener
    SS-->>C: progress THINKING "Reading your message"
    CH->>T: tool call
    T-->>SS: tool started: getOrderDetails
    SS-->>C: progress TOOL "Looking up the order"
    CH-->>SS: the finished, guard-checked ChatReply
    SS-->>C: reply {the same JSON as the normal answer}
```

* The answer text is sent in one piece at the end, not word by word, because the reply guard needs the whole answer
  before the customer may see any of it. The progress messages are fixed texts per tool, never model output.
* Everything else (memory, guards, escalation, audit, metrics) is the same code as the JSON chat.
* The worker thread keeps the request's correlation id and trace id, so the logs of a streamed chat look like the logs
  of a normal one.

## Model choice

The model was chosen by measuring several local models on scripted customer conversations
(`AgentConversationEvaluationTest`, report in [milestones/M3-agent-evaluation.md](milestones/M3-agent-evaluation.md)).
The same test now also covers cancellations, replacement offers, asking for a person and other languages: French,
the five Indian languages, Hindi in Latin letters and Japanese (30 scenarios; results in
[milestones/M4-agent-evaluation.md](milestones/M4-agent-evaluation.md)).
To measure another model (about 22 minutes per model on a CPU; add `-DagentEval.scenarios=R2,X2` to run only some):

```bash
mvn -pl agent-service test -Dtest=AgentConversationEvaluationTest -DagentEval=true \
    -Dagent.usage.chat-model=<model>
# report: agent-service/target/agent-eval/<model>.md
```
