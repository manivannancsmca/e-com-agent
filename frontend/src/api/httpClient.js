// The only place that talks to the backend. Every file in src/api uses `httpClient` from here.
// It adds the base URL and the login token, waits at most a limited time, and turns error answers
// into an ApiError with a message that can be shown to the user.

import { config } from '../config.js';
import { clearSession, getAccessToken } from '../utils/tokenStorage.js';

/**
 * The error every API function throws. Pages show `error.message` to the user.
 * The backend describes errors as JSON "problem details", for example:
 *   { "status": 409, "code": "INSUFFICIENT_STOCK", "detail": "Only 2 left.", "correlationId": "..." }
 */
export class ApiError extends Error {
  constructor(
    message,
    { status = 0, code = 'UNKNOWN_ERROR', correlationId = null, fieldErrors = [] },
  ) {
    super(message);
    this.name = 'ApiError';
    this.status = status; // HTTP status code; 0 when there was no answer at all
    this.code = code; // stable error code, e.g. INSUFFICIENT_STOCK; use it in `if` checks, not the message
    this.correlationId = correlationId; // appears in every backend log line of this request
    this.fieldErrors = fieldErrors; // [{ field, message }] when the backend rejected form fields
  }
}

// Used when the answer has no message of its own (for example, the gateway refused the request).
const DEFAULT_ERROR_MESSAGES = {
  400: 'The request is not valid.',
  401: 'Please sign in again.',
  403: 'You are not allowed to do this.',
  404: 'Not found.',
  429: 'Too many requests. Please wait a moment and try again.',
  500: 'Something went wrong on the server. Please try again later.',
  502: 'The service is not available right now. Please try again later.',
  503: 'The service is not available right now. Please try again later.',
  504: 'The service took too long to answer. Please try again.',
};

/**
 * Sends one request and returns the JSON answer (or null when the answer is empty).
 *
 * @param {string} method GET, POST, PUT, PATCH or DELETE
 * @param {string} path the part after the base URL, e.g. "/orders/ORD-1001"
 * @param {object} [options]
 * @param {object} [options.body] sent as JSON
 * @param {object} [options.params] added to the URL as ?name=value (empty values are left out)
 * @param {number} [options.timeoutMs] how long to wait for the answer
 * @param {object} [options.headers] extra headers, e.g. { 'Idempotency-Key': '...' }
 */
async function request(
  method,
  path,
  { body, params, timeoutMs = config.apiTimeoutMs, headers: extraHeaders = {} } = {},
) {
  const headers = { Accept: 'application/json', ...extraHeaders };
  if (body !== undefined) {
    headers['Content-Type'] = 'application/json';
  }

  const token = getAccessToken();
  if (token) {
    headers.Authorization = `Bearer ${token}`;
  }

  let response;
  try {
    response = await fetch(buildUrl(path, params), {
      method,
      headers,
      body: body === undefined ? undefined : JSON.stringify(body),
      signal: AbortSignal.timeout(timeoutMs),
    });
  } catch (error) {
    throw connectionError(error);
  }

  const data = await readJson(response);
  if (response.ok) {
    return data;
  }
  throw errorFromAnswer(response, data, token);
}

/**
 * Sends a POST request and reads the answer as server-sent events (the assistant chat uses this).
 * Calls onEvent(name, data) for every event as soon as it arrives, and returns when the server ends
 * the stream. An "error" event becomes an ApiError, just like an error answer.
 *
 * The browser's EventSource cannot send a POST body or the Authorization header, so we read the
 * stream from fetch() ourselves. Each event looks like this, and ends with an empty line:
 *   event:progress
 *   data:{"step":"TOOL","tool":"getOrderDetails","message":"Looking up the order"}
 *
 * @param {string} path the part after the base URL, e.g. "/agent/chat"
 * @param {object} body sent as JSON
 * @param {object} options
 * @param {(name: string, data: object) => void} options.onEvent called for every event except "error"
 * @param {number} [options.timeoutMs] how long the whole stream may take
 */
async function postEventStream(path, body, { onEvent, timeoutMs = config.apiTimeoutMs }) {
  const headers = { Accept: 'text/event-stream', 'Content-Type': 'application/json' };
  const token = getAccessToken();
  if (token) {
    headers.Authorization = `Bearer ${token}`;
  }

  let response;
  try {
    response = await fetch(buildUrl(path), {
      method: 'POST',
      headers,
      body: JSON.stringify(body),
      signal: AbortSignal.timeout(timeoutMs),
    });
  } catch (error) {
    throw connectionError(error);
  }
  // Errors before the stream starts (invalid request, too many requests) are normal JSON answers.
  if (!response.ok) {
    throw errorFromAnswer(response, await readJson(response), token);
  }

  const reader = response.body.getReader();
  const decoder = new TextDecoder();
  let buffer = ''; // text received but not handled yet: the start of an event that is not complete
  let finished = false;
  while (!finished) {
    let chunk;
    try {
      chunk = await reader.read();
    } catch (error) {
      throw connectionError(error);
    }
    finished = chunk.done;
    buffer += decoder.decode(chunk.value, { stream: !finished });

    // Handle every complete event (it ends with an empty line) and keep the rest for later.
    let eventEnd = buffer.indexOf('\n\n');
    while (eventEnd !== -1) {
      handleEvent(buffer.slice(0, eventEnd), onEvent);
      buffer = buffer.slice(eventEnd + 2);
      eventEnd = buffer.indexOf('\n\n');
    }
  }
}

/** Reads one event ("event:..." and "data:..." lines). The data of our events is always JSON. */
function handleEvent(text, onEvent) {
  let name = 'message';
  let data = '';
  for (const line of text.split('\n')) {
    if (line.startsWith('event:')) {
      name = line.slice('event:'.length).trim();
    } else if (line.startsWith('data:')) {
      data += line.slice('data:'.length);
    }
  }
  if (!data) {
    return;
  }

  const parsed = JSON.parse(data);
  if (name === 'error') {
    throw new ApiError(
      parsed.detail || DEFAULT_ERROR_MESSAGES[parsed.status] || 'Something went wrong.',
      {
        status: parsed.status,
        code: parsed.code,
        correlationId: parsed.correlationId,
      },
    );
  }
  onEvent(name, parsed);
}

/** fetch only throws when no answer arrived (or it stopped arriving): timeout, no network, or the server is down. */
function connectionError(error) {
  if (error.name === 'TimeoutError') {
    return new ApiError('The server took too long to answer. Please try again.', {
      code: 'TIMEOUT',
    });
  }
  return new ApiError('Cannot reach the server. Check your connection and try again.', {
    code: 'NETWORK_ERROR',
  });
}

/** The ApiError for an error answer (status 4xx or 5xx). */
function errorFromAnswer(response, data, token) {
  // We sent a token and it was refused: it expired, or the user service restarted with a new key.
  if (response.status === 401 && token) {
    clearSession();
    window.location.assign('/login?sessionExpired=true');
  }

  const message =
    data?.detail ||
    DEFAULT_ERROR_MESSAGES[response.status] ||
    `Request failed (HTTP ${response.status}).`;

  return new ApiError(message, {
    status: response.status,
    code: data?.code || `HTTP_${response.status}`,
    correlationId: data?.correlationId || response.headers.get('X-Correlation-Id'),
    fieldErrors: data?.errors || [],
  });
}

/** Example: buildUrl('/orders', { page: 0, status: '' }) returns "/api/v1/orders?page=0". */
function buildUrl(path, params = {}) {
  const query = new URLSearchParams();
  for (const [name, value] of Object.entries(params)) {
    if (value !== undefined && value !== null && value !== '') {
      query.append(name, value);
    }
  }
  const queryString = query.toString();
  return config.apiBaseUrl + path + (queryString ? `?${queryString}` : '');
}

/** Some answers have no body (204 No Content, or errors from the gateway), and some are not JSON. */
async function readJson(response) {
  const text = await response.text();
  if (!text) {
    return null;
  }
  try {
    return JSON.parse(text);
  } catch {
    return null;
  }
}

export const httpClient = {
  get: (path, options) => request('GET', path, options),
  post: (path, body, options) => request('POST', path, { ...options, body }),
  put: (path, body, options) => request('PUT', path, { ...options, body }),
  patch: (path, body, options) => request('PATCH', path, { ...options, body }),
  delete: (path, options) => request('DELETE', path, options),
  postEventStream,
};
