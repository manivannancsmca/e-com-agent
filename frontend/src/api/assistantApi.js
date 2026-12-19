// Agent service: chat with the AI assistant and your own AI usage (customers), the chats the assistant
// handed to a person (supervisors and admins), and the customers' AI budgets (admins).
import { config } from '../config.js';
import { ApiError, httpClient } from './httpClient.js';

/**
 * Sends a message and returns the assistant's answer:
 * { reply, status, pendingActions: [{ actionId, orderNumber, productName, amount, currency, ... }],
 *   usage: { inputTokens, outputTokens, totalTokens }, latencyMs }.
 *
 * The AI model runs locally and can take minutes, so the answer is streamed: while the assistant works,
 * onProgress(text) is called with what it is doing, e.g. "Looking up the order". The answer itself
 * arrives in one piece at the end, after the backend has checked it.
 */
export async function sendChatMessage(sessionId, message, onProgress) {
  let answer = null;
  await httpClient.postEventStream(
    '/agent/chat',
    { sessionId, message },
    {
      timeoutMs: config.chatTimeoutMs,
      onEvent: (name, data) => {
        if (name === 'progress') {
          onProgress(data.message);
        } else if (name === 'reply') {
          answer = data;
        }
      },
    },
  );

  // The stream ended without an answer, for example because the connection was cut.
  if (!answer) {
    throw new ApiError('The answer was interrupted. Please try again.', {
      code: 'STREAM_INTERRUPTED',
    });
  }
  return answer;
}

/**
 * The recent messages of a conversation: { sessionId, messages: [{ role, text, at, usage, latencyMs }] }.
 * Only the assistant's answers have usage (tokens) and latencyMs (how long the answer took).
 */
export function getChatHistory(sessionId) {
  return httpClient.get(`/agent/sessions/${encodeURIComponent(sessionId)}/messages`);
}

/** Deletes a conversation on the server. */
export function deleteChatSession(sessionId) {
  return httpClient.delete(`/agent/sessions/${encodeURIComponent(sessionId)}`);
}

/** Submits a refund request the assistant prepared. Returns { status, message, refundStatus, ... }. */
export function confirmAction(actionId) {
  return httpClient.post(`/agent/actions/${encodeURIComponent(actionId)}/confirm`);
}

/** Throws away a refund request the assistant prepared. */
export function cancelAction(actionId) {
  return httpClient.post(`/agent/actions/${encodeURIComponent(actionId)}/cancel`);
}

/**
 * Your own AI assistant usage and limits (customers):
 * { status: 'ACTIVE' | 'SUSPENDED', timeZone, currency, requestsInProgress,
 *   limits: [{ limitType, limit, used, remaining, enforced }] }.
 * The backend takes the customer from the sign-in token, so there is no id to pass.
 */
export function getMyAiUsage() {
  return httpClient.get('/agent/usage/me');
}

// ---- Escalated chats (SUPERVISOR and ADMIN) ----

/**
 * One page of the chats the assistant handed to a person, with the given status ('OPEN' or 'CLOSED'):
 * { content: [{ escalationId, customerId, reason, customerMessage, status, createdAt, closedAt, replyCount }],
 *   page, size, totalElements, totalPages }.
 * Open cases come oldest first, closed cases most recently closed first.
 */
export function getEscalations({ status = 'OPEN', page = 0, size = 10 } = {}) {
  return httpClient.get('/agent/escalations', { params: { status, page, size } });
}

/**
 * One escalated chat: the fields of the list, plus closedBy,
 * conversation: [{ role: 'CUSTOMER' | 'ASSISTANT', text, sentAt }] (a copy of the chat),
 * assistantSteps: [{ tool, arguments, outcome }] (what the assistant tried) and
 * replies: [{ message, repliedBy, repliedAt }].
 */
export function getEscalation(escalationId) {
  return httpClient.get(`/agent/escalations/${encodeURIComponent(escalationId)}`);
}

/**
 * Sends a reply to the customer; they get it as a notification. With close: true the case is closed too.
 * Returns the case again (like getEscalation).
 */
export function replyToEscalation(escalationId, { message, close }) {
  return httpClient.post(`/agent/escalations/${encodeURIComponent(escalationId)}/replies`, {
    message,
    close,
  });
}

/** Closes the case without a reply. The customer is not told. Returns the case again. */
export function closeEscalation(escalationId) {
  return httpClient.post(`/agent/escalations/${encodeURIComponent(escalationId)}/close`);
}

// ---- AI assistant budgets (ADMIN only) ----

/**
 * A customer's AI assistant budget:
 * { customerId, overrides, defaults, usage: { status, timeZone, dayStartedAt, currency, limits: [...] } }.
 * `overrides` is the customer's own settings (null when they have none), `defaults` the limits that apply
 * when a setting is empty, and `usage.limits` the limits in effect: [{ limitType, limit, used, remaining, enforced }].
 */
export function getAiBudget(customerId) {
  return httpClient.get(`/agent/usage/budgets/${customerId}`);
}

/**
 * The AI assistant usage of several customers in one request (e.g. a page of the users list), at most 100:
 * [{ customerId, status, limits: [...] }], like getMyAiUsage, each customer once.
 */
export function getAiUsageSummaries(customerIds) {
  return httpClient.get('/agent/usage/summaries', {
    params: { customerIds: customerIds.join(',') },
  });
}

/**
 * Replaces a customer's AI assistant settings and returns the budget again (like getAiBudget).
 * `settings`: { status: 'ACTIVE' | 'SUSPENDED', budgetEnabled, requestsPerMinute, ..., monthlyCostLimit }.
 * A limit that is null uses the default. See utils/budgetForm.js.
 */
export function updateAiBudget(customerId, settings) {
  return httpClient.put(`/agent/usage/budgets/${customerId}`, settings);
}
