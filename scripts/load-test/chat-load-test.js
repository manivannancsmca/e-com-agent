// Load test of the AI chat, end to end: test customers send chat messages through the gateway, like the web app.
// It shows how many messages the whole system answers per minute, how long customers wait, and what happens when
// the assistant is full (503 ASSISTANT_BUSY within a moment, docs/05-agent-workflow.md "When the assistant is busy").
//
// Run it with the k6 Docker image from the project folder (docs/11-model-serving-and-load-tests.md):
//   docker run --rm -i --add-host=host.docker.internal:host-gateway -v "$(pwd):/work" -w /work \
//     -e USERS=10 -e DURATION=5m grafana/k6:2.4.0 run scripts/load-test/chat-load-test.js
//
// Settings (all optional, -e NAME=value):
//   GATEWAY_URL     where the chat is sent                 default http://host.docker.internal:8080
//   USER_URL        the User service, for logins           default http://host.docker.internal:8081
//                   (straight to the service: the gateway allows only a few logins per minute from one address)
//   USERS           test customers, one per virtual user   default 10
//   DURATION        how long the customers keep chatting   default 3m (the access tokens last 60 minutes)
//   THINK_SECONDS   pause between two messages of one customer (plus up to 50% more, at random)   default 20
//   P95_SECONDS     the goal: 95% of answers within this many seconds   default 30
//   PASSWORD        the test customers' password           default LoadTest-dev-only-1
//
// The test customers are loadtest-001@example.test, loadtest-002@example.test, ... They are registered on the first
// run and used again later. Their messages count against their own AI budgets like anyone else's (6 a minute, 100 a
// day by default), so keep THINK_SECONDS at 10 or more.

import http from 'k6/http';
import { check, sleep } from 'k6';
import { Counter, Trend } from 'k6/metrics';

const GATEWAY_URL = __ENV.GATEWAY_URL || 'http://host.docker.internal:8080';
const USER_URL = __ENV.USER_URL || 'http://host.docker.internal:8081';
const USERS = Number(__ENV.USERS || 10);
const DURATION = __ENV.DURATION || '3m';
const THINK_SECONDS = Number(__ENV.THINK_SECONDS || 20);
const P95_SECONDS = Number(__ENV.P95_SECONDS || 30);
const PASSWORD = __ENV.PASSWORD || 'LoadTest-dev-only-1';

// Questions like real customers ask. Some need no tool, some one or two (policies, orders, stock).
const MESSAGES = [
  'Hi',
  'What is your return policy for electronics?',
  'Where is my latest order?',
  'How long does a refund take?',
  'Can I cancel an order that has not shipped yet?',
  'Do you have wireless headphones in stock?',
];

// What happened to each message. k6 prints these at the end.
const answered = new Counter('chat_answered'); // an answer, or an action waiting for the customer's confirmation
const escalated = new Counter('chat_escalated'); // handed to a human (a case was opened)
const modelBusy = new Counter('chat_model_busy'); // the model server itself said it is full (MODEL_BUSY)
const refusedBusy = new Counter('chat_refused_busy'); // 503 ASSISTANT_BUSY: no free place, refused at once
const rateLimited = new Counter('chat_rate_limited'); // 429: a customer's own limit was reached
const failed = new Counter('chat_failed'); // anything else: a real problem
const answerSeconds = new Trend('chat_answer_seconds'); // how long a customer waited for an answer
const refusalMs = new Trend('chat_refusal_ms', true); // how long a "busy" refusal took
const inputTokens = new Trend('chat_input_tokens'); // tokens sent to the model for one message (all tool rounds)
const outputTokens = new Trend('chat_output_tokens'); // tokens the model wrote for one message

export const options = {
  setupTimeout: '5m',
  scenarios: {
    customers: {
      executor: 'constant-vus',
      vus: USERS,
      duration: DURATION,
      gracefulStop: '5m', // let messages that are being answered finish
    },
  },
  thresholds: {
    [`chat_answer_seconds`]: [`p(95)<${P95_SECONDS}`],
    chat_failed: ['count==0'],
  },
};

// Runs once before the test: logs every test customer in (registers them on the first run).
export function setup() {
  const tokens = [];
  for (let i = 1; i <= USERS; i++) {
    const email = `loadtest-${String(i).padStart(3, '0')}@example.test`;
    let token = login(email);
    if (!token) {
      register(email, i);
      token = login(email);
    }
    if (!token) {
      throw new Error(`Could not log in ${email}. Is the User service running at ${USER_URL}?`);
    }
    tokens.push(token);
  }
  return { tokens };
}

// Each virtual user is one customer who sends a message, reads the answer, pauses, and sends the next one.
// Three messages make one conversation; then the customer starts a new one.
export default function (data) {
  const token = data.tokens[(__VU - 1) % data.tokens.length];
  const sessionId = `loadtest-vu${__VU}-c${Math.floor(__ITER / 3)}`;
  const message = MESSAGES[(__VU + __ITER) % MESSAGES.length];

  const response = http.post(`${GATEWAY_URL}/api/v1/agent/chat`, JSON.stringify({ sessionId, message }), {
    headers: { 'Content-Type': 'application/json', Accept: 'application/json', Authorization: `Bearer ${token}` },
    timeout: '300s', // the gateway's own limit for the chat
    responseCallback: http.expectedStatuses(200, 503, 429),
    tags: { name: 'chat' },
  });
  record(response);

  sleep(THINK_SECONDS * (1 + Math.random() / 2));
}

function record(response) {
  if (response.status === 200) {
    const reply = response.json();
    answerSeconds.add(response.timings.duration / 1000);
    if (reply.usage && reply.usage.inputTokens != null) {
      inputTokens.add(reply.usage.inputTokens);
      outputTokens.add(reply.usage.outputTokens);
    }
    if (reply.status === 'ANSWERED' || reply.status === 'AWAITING_CONFIRMATION') {
      answered.add(1);
    } else if (reply.status === 'ESCALATED') {
      escalated.add(1);
    } else if (reply.status === 'MODEL_BUSY') {
      modelBusy.add(1);
    } else {
      failed.add(1, { status: reply.status });
    }
  } else if (response.status === 503 && codeOf(response) === 'ASSISTANT_BUSY') {
    refusedBusy.add(1);
    refusalMs.add(response.timings.duration);
  } else if (response.status === 429) {
    rateLimited.add(1);
  } else {
    failed.add(1, { status: String(response.status) });
  }
  check(response, { 'answered or refused cleanly': (r) => [200, 503, 429].includes(r.status) });
}

function codeOf(response) {
  try {
    return response.json('code');
  } catch (e) {
    return null;
  }
}

function login(email) {
  const response = http.post(`${USER_URL}/api/v1/auth/login`, JSON.stringify({ email, password: PASSWORD }), {
    headers: { 'Content-Type': 'application/json' },
    responseCallback: http.expectedStatuses(200, 401),
    tags: { name: 'login' },
  });
  return response.status === 200 ? response.json('accessToken') : null;
}

function register(email, number) {
  const body = JSON.stringify({ email, password: PASSWORD, fullName: `Load Test ${number}` });
  http.post(`${USER_URL}/api/v1/auth/register`, body, {
    headers: { 'Content-Type': 'application/json' },
    responseCallback: http.expectedStatuses(201, 409), // 409: registered before
    tags: { name: 'register' },
  });
}
