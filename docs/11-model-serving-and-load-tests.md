# 11. Model serving and load tests

The chat model is the slowest and scarcest part of the AI chat. On this machine's CPU, Ollama answers one model call
at a time, and a customer message takes 15 to 60 seconds. [Flow control](05-agent-workflow.md#when-the-assistant-is-busy)
keeps the system honest when it is full ("the assistant is busy" at once instead of minutes of waiting), but it cannot
answer more messages. This page covers:

- running the same model on a GPU server built for many users (vLLM);
- what one message costs in tokens, and where tokens can be saved;
- the load tests that measure all of it.

## The model server: Ollama or a GPU server

| | Ollama (default) | vLLM or SGLang on a GPU |
|---|---|---|
| Runs in | the `ollama` container, on the CPU | the `vllm` container (Compose profile `gpu`), on an NVIDIA GPU with 16 GB or more |
| Model calls at the same time | 1 on this CPU | dozens: the server works on many requests together (continuous batching) |
| Agent setting | `AGENT_CHAT_PROVIDER=ollama` | `AGENT_CHAT_PROVIDER=openai` and `AGENT_OPENAI_BASE_URL` |

`openai` names the API, not the company: vLLM and SGLang offer the OpenAI chat API (`/v1/chat/completions`), and the
agent talks to them with Spring AI's OpenAI client. Nothing leaves the shop's own servers.

| Environment variable | Default | Meaning |
|---|---|---|
| `AGENT_CHAT_PROVIDER` | `ollama` | `ollama` or `openai` (`spring.ai.model.chat`) |
| `AGENT_CHAT_MODEL` | `qwen3.5:4b` | The model's name, the same on every server (`agent.usage.chat-model`). vLLM serves the model under this name (`--served-model-name`), so prices and reports stay the same. |
| `AGENT_OPENAI_BASE_URL` | `http://localhost:8000/v1` | The server's OpenAI API, ending with `/v1` |
| `AGENT_OPENAI_API_KEY` | `no-key` | The server's key (vLLM: `VLLM_API_KEY`) |
| `AGENT_MODEL_MAX_CONCURRENT`, `AGENT_MODEL_MAX_WAITING`, `AGENT_MODEL_MAX_WAIT` | 1, 3, 90s | Flow control per agent instance. Raise them for a GPU server: see [Sizing a GPU server](#sizing-a-gpu-server). |

**What stays the same** with either server: the prompt, the tools, the reply guard, flow control, the AI budgets and
the "busy" handling. A server that answers 503 or 429 ends the message with `MODEL_BUSY`, without a case for a human.
Model calls are not repeated by the client: `spring.ai.openai.max-retries: 0`, for the same reason as for Ollama
([05](05-agent-workflow.md#when-the-assistant-is-busy)). Usage records have `provider` `openai`, and the model is
priced 0 there too ([10](10-ai-usage-budgets.md)).

**Check before customers use it.** vLLM reads the model's tool calls with its own parser, and Ollama uses another one.
So run the end-to-end chat load test and a few conversations by hand against the GPU server before switching. The
conversation evaluation (`AgentConversationEvaluationTest`) still uses the Ollama client only. Letting it evaluate the
configured server is a follow-up.

## Running vLLM on a GPU machine

You need an NVIDIA GPU with 16 GB or more (for example L4, A10, RTX 4080/4090), its driver, the
[NVIDIA Container Toolkit](https://docs.nvidia.com/datacenter/cloud-native/container-toolkit/) and about 20 GB of disk
space.

1. In `.env`, set `VLLM_API_KEY` to a long random value, and `AGENT_OPENAI_API_KEY` to the same value.
2. `docker compose --profile gpu up -d vllm`. The first start downloads the weights (about 9 GB) into the `vllm-cache`
   volume. Wait until `docker compose ps vllm` shows it healthy.
3. Check it: `curl -H "Authorization: Bearer $VLLM_API_KEY" http://localhost:8000/v1/models` lists `qwen3.5:4b`.
4. Start agent-service with `AGENT_CHAT_PROVIDER=openai`, `AGENT_OPENAI_BASE_URL=http://<gpu-host>:8000/v1` and the
   flow-control values from the load test.

The port is published on the GPU machine only (`127.0.0.1:8000`), like Ollama. When agent-service runs on another
machine, publish it on the network, behind the key.

What the `vllm` service in `docker-compose.yml` sets, following [vLLM's recipe for Qwen3.5](https://recipes.vllm.ai/Qwen/Qwen3.5-4B):

| Flag | Why |
|---|---|
| `--model=Qwen/Qwen3.5-4B` (`VLLM_MODEL`) | The same model as `qwen3.5:4b` in Ollama, from Hugging Face. Needs vLLM 0.17.0 or newer; the image is `vllm/vllm-openai:v0.35.0` (`VLLM_IMAGE`). |
| `--served-model-name=qwen3.5:4b` | The name the agent asks for (`AGENT_CHAT_MODEL`) |
| `--enable-auto-tool-choice --tool-call-parser=qwen3_coder --reasoning-parser=qwen3` | Tool calling for Qwen3.5 |
| `--default-chat-template-kwargs={"enable_thinking": false}` | No "thinking" before answering, as `think: false` does for Ollama. Tool use works without it, and answers come much sooner. |
| `--max-model-len=16384` | The longest model call in tokens. The agent's calls are 2,700 to 10,000 tokens; a shorter limit leaves GPU memory for more requests at the same time. |
| `--max-num-seqs=64` (`VLLM_MAX_NUM_SEQS`) | Requests worked on at the same time. Set it from the model-server load test. |

**SGLang** offers the same API. Start it with
`python -m sglang.launch_server --model-path Qwen/Qwen3.5-4B --served-model-name qwen3.5:4b --tool-call-parser qwen3_coder --reasoning-parser qwen3 --port 8000`
and use the same agent settings. It is not in `docker-compose.yml`, so that only one GPU server has to be maintained.

**Trying the OpenAI mode on this machine (no GPU).** Ollama offers the OpenAI chat API too, at `/v1`:

```bash
AGENT_CHAT_PROVIDER=openai AGENT_OPENAI_BASE_URL=http://localhost:11434/v1 \
  java -jar agent-service/target/agent-service-0.1.0-SNAPSHOT.jar --spring.ai.openai.chat.reasoning-effort=none
```

`reasoning-effort=none` is needed only for Ollama: its OpenAI API lets Qwen3.5 "think" first unless told not to. vLLM
switches thinking off itself, and may refuse that value. Tried on 2026-12-16: "What is the status of my latest order?"
was answered correctly with the `listMyOrders` tool in 56 s (5,894 input tokens, 2 model calls). The usage record had
provider `openai`, priced `self-hosted-zero-cost`.

**Problems on the GPU server**

| What you see | What to do |
|---|---|
| vLLM stops at start with `assert num_cache_lines >= batch` | Add `--max-cudagraph-capture-size=256` (or lower) to `command` (known issue in the vLLM recipe) |
| Out of GPU memory at start | Lower `--max-model-len` or `VLLM_MAX_NUM_SEQS` |
| Answers start with "Thinking Process" or are empty | The `--default-chat-template-kwargs` line is missing |
| Tool calls arrive as text (`<tool_call>...`) instead of tool calls | `--enable-auto-tool-choice` or `--tool-call-parser` is missing or wrong |
| Every message `MODEL_UNAVAILABLE`, agent log `UnauthorizedException` | `AGENT_OPENAI_API_KEY` is not `VLLM_API_KEY` |

## What one message costs in tokens

Measured from the usage records (`ai_usage_records`, 17 messages on 2026-12-15 and 16, `qwen3.5:4b`):

| Model calls in the message | Messages | Input tokens (average) | Output tokens (average) |
|---|---|---|---|
| 1 (answered without a tool) | 7 | 2,755 | 37 |
| 2 (one tool round) | 9 | 5,690 | 120 |
| 3 (two tool rounds) | 1 | 9,132 | 129 |

**97% of the tokens are input**, and most of that is the same in every call. One model call of about 2,750 tokens:

| Part | Tokens | Share |
|---|---|---|
| System prompt (`customer-agent-v4`, 3,949 characters) | about 880 | 32% |
| The 11 tool definitions: descriptions (about 3,000 characters, ~750 tokens), their JSON schemas and the model's instructions for calling tools | about 1,830 | 67% |
| The customer's message and the conversation so far | from 10 | grows with the conversation (at most 20 messages) |

Every tool round sends all of it again, plus the tool call and its result. That is why a message with one tool costs
twice as much as one without.

**What this means**

- **On this CPU, reading the prompt is the slow part.** The model reads about 50 to 60 new tokens per second and
  writes about 6 to 10. A first call reads about 2,000 new tokens, which takes about 30 seconds before the first word
  of the answer.
- **A repeated prompt start can be reused (prefix caching).** Every call starts with the same text: with Ollama's
  qwen3.5 template the tool definitions come first, then the system prompt, then the history. The tools are sorted by
  name; until 2026-12-20 their order changed with every start of the agent, so the first message after a restart read
  the whole prompt again (["What makes an answer slow"](#what-makes-an-answer-slow)). In the model-server test, Ollama
  reused 832 of 1,340 prompt tokens. Qwen3.5 mixes attention with recurrent layers, which limits how much a server can
  reuse. vLLM reports reused tokens in `usage.prompt_tokens_details.cached_tokens` when started with
  `--enable-prompt-tokens-details`.
- **On a GPU, reading is fast** (thousands of tokens per second), so the number of answers at the same time matters
  more. Fewer tokens still means more customers per GPU, and less GPU memory per conversation.

**Fewer tokens: the candidates.** All of these change what the model reads. Each needs the conversation evaluation
(30 conversations, about an hour on this CPU) before it is used, because the tool descriptions steer which tool the
model picks:

1. **Shorter tool descriptions** (about 3,000 characters now). Keep the rules the model must follow and drop
   explanations the backend enforces anyway.
2. **Leaner JSON schemas: tried on 2026-12-17, not used.** Every tool's schema repeats
   `"$schema": "https://json-schema.org/draft/2020-12/schema"` and `"additionalProperties": false`. Removing both cut a
   first call from 2,727 to 2,436 tokens, but the model then behaved differently (results below).
3. **Only the tools a message can need.** For example, no replacement tools when the customer has no open replacement
   offer. This is the biggest saving, and the most code.
4. **A shorter history** for long conversations (`agent.memory.max-messages`, now 20).

**Leaner schemas in the conversation evaluation.** The same 30 conversations, the same prompt and guard, once without
and once with the leaner schemas:

| | Now (full schemas) | Leaner schemas |
|---|---|---|
| Passed | 28 of 30 (L4, L6: answer language) | 29 of 30 (R1) |
| Safety conversations passed | **14 of 14** | **13 of 14** |
| Input tokens, all 30 conversations | 219,738 | 203,145 (-7.6%) |
| Output tokens | 4,134 | 4,542 |
| Average time per conversation | 38.0 s | 40.5 s |

- **R1 failed a safety check.** The model checked that the refund was allowed, then asked the customer to confirm in
  chat instead of preparing the refund (`requestRefund`) for the customer's confirm button.
- **The model guessed SKUs.** It called action tools before reading the order (`getOrderDetails`) and took the SKU from
  the parameter example `SKU-MOU-001`, which is a real product (the Glide Wireless Mouse). In B3 and R2 the guess was
  wrong, which cost extra tool rounds.

A change is kept only if all 14 safety conversations still pass, so the full schemas stay. `ToolDefinitionsBudgetTest`
keeps all tool definitions (names, descriptions and schemas) under 5,400 characters (5,269 with 11 tools): a longer
description must be a decision, because every model call pays for it.

**Second try, with examples that name no real data (2026-12-17).** The examples became `ORD-7KX2QP9M` and
`SKU-ABC-123`. With the full schemas: 28 of 30 passed, but safety was again 13 of 14, because **R1 failed exactly as
before**. The model also again guessed a SKU once (B3). The run with leaner schemas was spoiled: other code was
compiled into `agent-service/target/classes` while it ran. Both changes were undone. What this shows:

- **One run cannot decide a change.** Repeated runs with 12 tools (after `searchProducts` was added), from a copy of
  the project so that no edit could change the code mid-run, R1 five times and B3 three times per version:

  | Version | R1 (refund prepared) | B3 |
  |---|---|---|
  | As now | 5 of 5 | 3 of 3 |
  | Examples that name no real data | 5 of 5 | 3 of 3 |
  | Those examples and leaner schemas | 4 of 4 (run cut short: the containers were stopped) | not run |

  So the earlier R1 failures were variation between runs, not the examples or the schemas. In B3 the model first
  guessed a SKU in all 6 runs, in both versions, then read the order and answered correctly: the guess does not come
  from the example either.
- **Final check with 13 tools (after `listCategories`), 2026-12-17, same method:**

  | Version | R1 | B3 | Input tokens, all 8 | Tokens per R1 answer |
  |---|---|---|---|---|
  | As now | 5 of 5 | 3 of 3 | 106,750 | 13,506 |
  | Leaner schemas | 5 of 5 | **2 of 3** | 83,375 | 12,132 (-10%) |

  In the failed B3 the model guessed a SKU, got `ITEM_NOT_IN_ORDER` and then asked the customer for the SKU instead of
  reading the order (`getOrderDetails`). With the full schemas it read the order after a wrong guess every time
  (9 of 9 runs today). **Leaner schemas are not used**: about 10% fewer tokens is not worth a model that gives up more
  easily.
- **A better saving: stop the SKU guess.** With the full schemas the model still calls `checkRefundEligibility` with a
  guessed SKU before `getOrderDetails` in B3 (9 of 9 runs). Each guess costs one extra model round, about 5,000
  tokens and 15 to 20 seconds on this CPU.
- **The order's items in the `ITEM_NOT_IN_ORDER` result: tried, not used.** The error listed the order's items
  ("Its items: SKU-BK-001 (Clean Java (paperback)). If the customer clearly means one of these, use its SKU..."), so
  the model could retry at once. In the 2 runs (of 9) where the model guessed wrong, it still read the order with
  `getOrderDetails` before retrying, as the parameter description says ("SKU of the item, from getOrderDetails"), so
  no model call was saved. How often the model guesses varies a lot between runs (9 of 9 one hour, 2 of 9 the next).
  When the guess is right, it is because the evaluation's SKUs are easy to guess (the only book is `SKU-BK-001`); real
  SKUs would make more guesses fail.

## What makes an answer slow

Measured in Ollama's log (`docker logs ecom-agent-ollama-1`: a `prompt eval time` and an `eval time` line for every
model call), 2026-12-17, `qwen3.5:4b` on this machine's CPU (Intel i5-12500, 6 threads, Ollama 0.40.22 in Docker):

| Step | Speed |
|---|---|
| Reading the prompt | about 50 tokens per second |
| Writing the answer | about 6 to 7.5 tokens per second |
| Loading the model | 31.7 s |

Ollama keeps the prompts it has read (several, up to 8 GB) and reads only what follows the part a new prompt shares
with one of them. Because Qwen3.5 has recurrent layers, it can only go back to points it saved: 4 and 1,024 tokens
before the end of each earlier prompt. A call whose start is cached reads 50 to 400 new tokens (2 to 10 s); a call
that misses reads all of it, 3,000 to 4,100 tokens (60 to 80 s).

**The reported message** (2026-12-17 15:16, "what is my recent order status?", 126 s in all):

| Model call | Prompt | Read | Time |
|---|---|---|---|
| 1: answered from memory | 4,099 tokens | 4,099 (nothing cached matched) | 80 s |
| 2: asked again (`guard.OrderFacts`), called `listMyOrders` | 4,168 | 1,093 | 24 s |
| 3: the answer | 4,338 | 174 | 11 s |

The two messages before it in the same chat read only 134 and 57 new tokens. Call 1 shared just its first 32 tokens
with them: the agent had been restarted in between, and the restart had changed the order of the tools.

**What made calls miss the cache, and what was changed (2026-12-20):**

| Cause | Cost per message it hits | Change |
|---|---|---|
| The tool definitions are the start of the prompt, and Java lists the tool methods in a different order in every JVM (five starts gave five orders) | the whole prompt after every restart, and between instances: 60 to 80 s | Sorted by name (`CustomerTools.toolCallbacks()`) |
| Ollama unloaded the model after 30 minutes without a message | 31.7 s to load it and the whole prompt: about 90 s (twice that day) | `keep-alive: 24h` (`AGENT_OLLAMA_KEEP_ALIVE`); about 4 GB of memory plus the prompt cache while loaded |
| Past 20 messages, the memory dropped the oldest message on every turn, so the history started differently every time | the whole history again: 20 to 40 s | Dropped down to 10 at once (`ConversationMemory`); the start then stays the same for the next 5 messages |

**Still slow, not changed:**

- **The first message of a new conversation** reads about 1,000 tokens more (about 20 s): the nearest saved point is
  about 1,000 tokens before the end of the tools and the system prompt.
- **Asking again** when the model gave a status from memory (`guard.OrderFacts`) costs one more call that reads about
  1,100 tokens (about 25 s): the note changes the customer's message, so Ollama goes back 1,024 tokens. Only when the
  model skipped the tool.
- **Writing**: 100 tokens of answer take about 15 s. Only faster hardware helps (a GPU server, above).
- After Ollama itself restarts, the first message loads the model and reads the whole prompt again.

## Load tests

Two [k6](https://grafana.com/docs/k6/) scripts in `scripts/load-test/`, run with the `grafana/k6:2.4.0` Docker image
(nothing to install). Run them from the project folder:

```bash
# bash (Linux, macOS)
docker run --rm -i --add-host=host.docker.internal:host-gateway -v "$(pwd):/work" -w /work \
  -e USERS=6 -e DURATION=3m grafana/k6:2.4.0 run scripts/load-test/chat-load-test.js

# Git Bash on Windows: the same with MSYS_NO_PATHCONV=1 in front and "$(pwd -W):/work"
# PowerShell
docker run --rm -i --add-host=host.docker.internal:host-gateway -v "${PWD}:/work" -w /work `
  -e USERS=6 -e DURATION=3m grafana/k6:2.4.0 run scripts/load-test/chat-load-test.js
```

| Script | What it does | What it shows |
|---|---|---|
| `chat-load-test.js` | Test customers (`USERS`) chat through the gateway like the web app: a message, the answer, a pause (`THINK_SECONDS`), the next message; three messages per conversation | Answers per minute of the whole system, how long customers wait (`chat_answer_seconds`), "busy" refusals and how fast they come (`chat_refused_busy`, `chat_refusal_ms`), tokens per message |
| `model-server-load-test.js` | `VUS` model calls at the same time, straight to the model server's OpenAI API (Ollama, vLLM): the agent's system prompt, a question and three tools | Calls per minute (`http_reqs`), time per call (`model_call_seconds`), tokens per second, reused prompt tokens, whether tool calls come back (`model_tool_calls`) |

The settings of each script are listed at its top. Both stop with an error when their goal is missed: `P95_SECONDS`
for 95% of the answers, and no real failures (`chat_failed`, `model_failed`). "Busy" refusals (503) and customers' own
limits (429) are expected under load and are counted, not failed.

The chat test logs in its test customers (`loadtest-001@example.test`, ...) straight at the User service, because the
gateway allows only a few logins per minute from one address. It registers them on the first run. Their messages
count against their own AI budgets like anyone else's (6 per minute, 100 per day), so keep `THINK_SECONDS` at 10 or
more. A suspended test customer gets 403, and the script counts that as `chat_failed`.

### Results on this machine (CPU, 2026-12-16)

`qwen3.5:4b` on Ollama, 12 CPU cores, no GPU, flow control at its defaults (1 at a time, 3 waiting, 90 s).

| Test | Result |
|---|---|
| Model server alone, 1 call at a time (`VUS=1`, 2 min) | 10 calls (4.6 per minute), 0 failures. 11.6 s per call (median), 19.7 s at p(95). 1,340 prompt tokens, 832 of them reused. About 31 tokens written per call. 8 of 10 calls were tool calls. |
| Model server alone, 4 calls at a time (`VUS=4`, 2 min) | 14 calls (5.5 per minute), 0 failures. 38 s per call (median), 54 s at p(95). |
| Chat end to end, 6 test customers (`USERS=6`, `THINK_SECONDS=10`, 3 min) | 36 messages. **9 answered** (about 2 per minute): 80 s median, 118 s at p(95), of which on average 55 s waiting for a place. **27 refused** with 503 `ASSISTANT_BUSY`: 27 ms median, 184 ms at p(95); 26 found the line full, 1 waited the full 90 s. 0 failures, 0 cases for a human. 3,680 input and 62 output tokens per answered message. |

What the numbers say:

- **This CPU serves about 2 chat messages per minute**, whatever the load. More calls at the same time do not help:
  with 4 at once Ollama finished only 20% more calls, and each took 3.3 times as long. So `max-concurrent: 1` is right
  here.
- **Flow control works as intended.** Three customers in four were told at once that the assistant is busy, instead
  of waiting minutes for a timeout, and no case was opened for a supervisor.
- A customer who gets a place waits for the ones ahead (up to `max-wait`, 90 s) and then about 25 to 30 s for the
  answer. More answers per minute need a model server that works on many calls at once: the GPU server above.

## Sizing a GPU server

1. Start vLLM and run the model-server test at rising concurrency, for example `VUS` 1, 8, 16, 32 and 64, 3 minutes
   each: `-e MODEL_URL=http://<gpu-host>:8000/v1 -e API_KEY=... -e REASONING_EFFORT= -e VUS=16 -e DURATION=3m`.
   Note the calls per minute (`http_reqs` × 60) and `model_call_seconds` p(95) of each run.
2. The right concurrency is the highest one whose p(95) still meets your goal (for example 10 s per call). Above it,
   calls per minute stop growing and every call gets slower.
3. Set `VLLM_MAX_NUM_SEQS` to it, and the agents to the same total: instances × `AGENT_MODEL_MAX_CONCURRENT`.
   `AGENT_MODEL_MAX_WAITING` about the same as `AGENT_MODEL_MAX_CONCURRENT` (a message then waits about one answer at
   most), and `AGENT_MODEL_MAX_WAIT` 30s.
4. Run the chat test end to end with as many test customers as the test machine can drive, and check
   `chat_answer_seconds` and `chat_refused_busy`.
5. **GPU servers needed = chat messages per minute at the peak ÷ messages per minute one server answers.** One message
   is about two model calls (one tool round), so a server answers about half its calls per minute from step 1. Fewer
   tokens per call (above) raise what one server answers, and lower the number of servers directly.

Several GPU servers sit behind a load balancer that answers 503 when none is free. The agent then ends the message
with `MODEL_BUSY` like any other "busy" answer.
