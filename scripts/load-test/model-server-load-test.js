// Load test of the chat model server alone, through its OpenAI chat API (/v1/chat/completions). Ollama has this API
// too, so the same test measures Ollama on this CPU and vLLM or SGLang on a GPU server. It shows how many model calls
// a server finishes per minute, how long one takes when many run at the same time, and how many tokens per second it
// writes. Use it to choose a GPU and the agent's AGENT_MODEL_MAX_CONCURRENT (docs/11-model-serving-and-load-tests.md).
//
// Run it with the k6 Docker image from the project folder:
//   docker run --rm -i --add-host=host.docker.internal:host-gateway -v "$(pwd):/work" -w /work \
//     -e VUS=4 -e DURATION=3m grafana/k6:2.4.0 run scripts/load-test/model-server-load-test.js
//
// Settings (all optional, -e NAME=value):
//   MODEL_URL    the server's OpenAI API, ending with /v1     default http://host.docker.internal:11434/v1 (Ollama)
//                vLLM: http://<gpu-host>:8000/v1
//   MODEL        the model's name on that server              default qwen3.5:4b
//   API_KEY      the server's key, if it has one (vLLM: VLLM_API_KEY)
//   VUS          model calls at the same time                 default 1
//   DURATION     how long                                     default 2m
//   MAX_TOKENS   upper limit for one answer                   default 200
//   PROMPT       the agent's system prompt file to send       default customer-agent-v4
//   P95_SECONDS  the goal: 95% of calls within this many seconds   default 10
//   REASONING_EFFORT  default none: Ollama's OpenAI API lets Qwen3.5 "think" first unless this says none (the agent
//                switches thinking off too). For vLLM pass -e REASONING_EFFORT= (empty, not sent): the server
//                switches thinking off itself (docker-compose.yml).
//
// Every call sends the agent's real system prompt, a customer question and three tools shaped like the agent's own
// (not a copy of them), so the server parses tool calls under load too. One call of the real agent is larger: its
// eleven tool definitions add about 1,700 tokens (docs/11). The prompt is the same in every call, so a server that
// reuses a repeated prompt start (vLLM's prefix caching) has to read only the question.

import http from 'k6/http';
import { check } from 'k6';
import { Counter, Rate, Trend } from 'k6/metrics';

const MODEL_URL = __ENV.MODEL_URL || 'http://host.docker.internal:11434/v1';
const MODEL = __ENV.MODEL || 'qwen3.5:4b';
const API_KEY = __ENV.API_KEY || 'no-key';
const VUS = Number(__ENV.VUS || 1);
const DURATION = __ENV.DURATION || '2m';
const MAX_TOKENS = Number(__ENV.MAX_TOKENS || 200);
const PROMPT = __ENV.PROMPT || 'customer-agent-v4';
const P95_SECONDS = Number(__ENV.P95_SECONDS || 10);
const REASONING_EFFORT = __ENV.REASONING_EFFORT === undefined ? 'none' : __ENV.REASONING_EFFORT;

// open() reads a file once, when the test starts. The path is relative to this script.
const SYSTEM_PROMPT = open(`../../agent-service/src/main/resources/prompts/${PROMPT}.md`);

const QUESTIONS = [
  'Hi, can you help me?',
  'Where is my order ORD-1001?',
  'What is your return policy for electronics?',
  'Is the item WH-1000 in stock?',
  'How long does a refund take?',
];

const TOOLS = [
  tool('getOrderDetails', 'Reads one of the customer\'s orders: status, items, payment and delivery.', {
    orderNumber: { type: 'string', description: 'The order number, for example ORD-1001' },
  }),
  tool('searchPolicies', 'Searches the shop\'s policies (returns, refunds, delivery, warranty) for a question.', {
    question: { type: 'string', description: 'The customer\'s question in a few words' },
  }),
  tool('checkStock', 'Reads how many of a product are in stock.', {
    sku: { type: 'string', description: 'The product\'s SKU, for example WH-1000' },
  }),
];

const callSeconds = new Trend('model_call_seconds'); // one model call, from sending to the last token
const promptTokens = new Trend('model_prompt_tokens'); // tokens the server read
const cachedTokens = new Trend('model_cached_prompt_tokens'); // of these, reused from an earlier call (prefix cache)
const answerTokens = new Trend('model_answer_tokens'); // tokens the server wrote
const tokensPerSecond = new Trend('model_tokens_per_second'); // written tokens / call time, per call
const toolCalls = new Rate('model_tool_calls'); // share of calls answered with a tool call
const busy = new Counter('model_busy'); // 503 or 429: the server said it is full
const failed = new Counter('model_failed'); // any other failure

export const options = {
  scenarios: {
    calls: { executor: 'constant-vus', vus: VUS, duration: DURATION, gracefulStop: '4m' },
  },
  thresholds: {
    model_call_seconds: [`p(95)<${P95_SECONDS}`],
    model_failed: ['count==0'],
  },
};

export default function () {
  const question = QUESTIONS[(__VU + __ITER) % QUESTIONS.length];
  const body = {
    model: MODEL,
    temperature: 0.1,
    max_tokens: MAX_TOKENS,
    messages: [
      { role: 'system', content: SYSTEM_PROMPT },
      { role: 'user', content: question },
    ],
    tools: TOOLS,
  };
  if (REASONING_EFFORT) {
    body.reasoning_effort = REASONING_EFFORT;
  }

  const response = http.post(`${MODEL_URL}/chat/completions`, JSON.stringify(body), {
    headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${API_KEY}` },
    timeout: '240s', // the agent's own limit for one model call
    responseCallback: http.expectedStatuses(200, 503, 429),
  });

  if (response.status === 200) {
    const result = response.json();
    const seconds = response.timings.duration / 1000;
    callSeconds.add(seconds);
    if (result.usage) {
      promptTokens.add(result.usage.prompt_tokens);
      const details = result.usage.prompt_tokens_details; // only from servers that report it (Ollama does)
      if (details && details.cached_tokens != null) {
        cachedTokens.add(details.cached_tokens);
      }
      answerTokens.add(result.usage.completion_tokens);
      tokensPerSecond.add(result.usage.completion_tokens / seconds);
    }
    const message = result.choices[0].message;
    toolCalls.add(Array.isArray(message.tool_calls) && message.tool_calls.length > 0);
  } else if (response.status === 503 || response.status === 429) {
    busy.add(1);
  } else {
    failed.add(1, { status: String(response.status) });
  }
  check(response, { 'answered': (r) => r.status === 200 });
}

function tool(name, description, properties) {
  return {
    type: 'function',
    function: {
      name,
      description,
      parameters: { type: 'object', properties, required: Object.keys(properties) },
    },
  };
}
