import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { clearSession, getAccessToken } from '../utils/tokenStorage.js';
import { ApiError, httpClient } from './httpClient.js';

// Replace the real settings and token storage with simple test versions.
vi.mock('../config.js', () => ({
  config: { apiBaseUrl: '/api/v1', apiTimeoutMs: 1000 },
}));
vi.mock('../utils/tokenStorage.js', () => ({
  getAccessToken: vi.fn(),
  clearSession: vi.fn(),
}));

/** Builds a fake answer, like the one fetch() returns. */
function fakeResponse(status, body, headers = {}) {
  return new Response(body === undefined ? null : JSON.stringify(body), { status, headers });
}

/** Builds a fake server-sent-events answer that arrives in the given pieces of text. */
function fakeEventStream(pieces) {
  const encoder = new TextEncoder();
  const body = new ReadableStream({
    start(controller) {
      pieces.forEach((piece) => controller.enqueue(encoder.encode(piece)));
      controller.close();
    },
  });
  return new Response(body, { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
}

describe('httpClient', () => {
  let fetchMock;

  beforeEach(() => {
    fetchMock = vi.fn();
    vi.stubGlobal('fetch', fetchMock);
    vi.stubGlobal('window', { location: { assign: vi.fn() } });
    getAccessToken.mockReturnValue(null);
  });

  afterEach(() => {
    vi.unstubAllGlobals();
    vi.clearAllMocks();
  });

  it('returns the JSON answer and leaves empty parameters out of the URL', async () => {
    fetchMock.mockResolvedValue(fakeResponse(200, { content: [] }));

    const result = await httpClient.get('/orders', { params: { page: 0, status: '' } });

    expect(result).toEqual({ content: [] });
    expect(fetchMock.mock.calls[0][0]).toBe('/api/v1/orders?page=0');
  });

  it('sends the login token and the body as JSON', async () => {
    getAccessToken.mockReturnValue('my-token');
    fetchMock.mockResolvedValue(fakeResponse(201, { orderNumber: 'ORD-1' }));

    await httpClient.post('/orders', { items: [] });

    const options = fetchMock.mock.calls[0][1];
    expect(options.method).toBe('POST');
    expect(options.headers.Authorization).toBe('Bearer my-token');
    expect(options.headers['Content-Type']).toBe('application/json');
    expect(options.body).toBe('{"items":[]}');
  });

  it('sends extra headers such as an Idempotency-Key', async () => {
    fetchMock.mockResolvedValue(fakeResponse(201, { orderNumber: 'ORD-1' }));

    await httpClient.post('/orders', { items: [] }, { headers: { 'Idempotency-Key': 'key-123' } });

    const options = fetchMock.mock.calls[0][1];
    expect(options.headers['Idempotency-Key']).toBe('key-123');
    expect(options.headers.Accept).toBe('application/json');
  });

  it('turns a problem-details answer into an ApiError', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse(409, {
        status: 409,
        code: 'INSUFFICIENT_STOCK',
        detail: 'Only 2 left.',
        correlationId: 'abc-12345',
      }),
    );

    const error = await httpClient.post('/orders', {}).catch((caught) => caught);

    expect(error).toBeInstanceOf(ApiError);
    expect(error.message).toBe('Only 2 left.');
    expect(error.status).toBe(409);
    expect(error.code).toBe('INSUFFICIENT_STOCK');
    expect(error.correlationId).toBe('abc-12345');
  });

  it('uses a default message when the answer has no body', async () => {
    fetchMock.mockResolvedValue(fakeResponse(429, undefined, { 'X-Correlation-Id': 'gw-123456' }));

    const error = await httpClient.get('/orders').catch((caught) => caught);

    expect(error.message).toBe('Too many requests. Please wait a moment and try again.');
    expect(error.code).toBe('HTTP_429');
    expect(error.correlationId).toBe('gw-123456');
  });

  it('signs out and goes to the sign-in page when the token is refused', async () => {
    getAccessToken.mockReturnValue('expired-token');
    fetchMock.mockResolvedValue(fakeResponse(401, undefined));

    await httpClient.get('/users/me').catch(() => {});

    expect(clearSession).toHaveBeenCalled();
    expect(window.location.assign).toHaveBeenCalledWith('/login?sessionExpired=true');
  });

  it('does not sign out on a wrong password (no token was sent)', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse(401, { code: 'INVALID_CREDENTIALS', detail: 'Invalid email or password.' }),
    );

    const error = await httpClient.post('/auth/login', {}).catch((caught) => caught);

    expect(error.message).toBe('Invalid email or password.');
    expect(window.location.assign).not.toHaveBeenCalled();
  });

  it('reports a network error when the server cannot be reached', async () => {
    fetchMock.mockRejectedValue(new TypeError('Failed to fetch'));

    const error = await httpClient.get('/orders').catch((caught) => caught);

    expect(error.code).toBe('NETWORK_ERROR');
  });

  it('reads server-sent events one by one, also when an event arrives in pieces', async () => {
    getAccessToken.mockReturnValue('my-token');
    fetchMock.mockResolvedValue(
      fakeEventStream([
        'event:progress\ndata:{"message":"Reading your message"}\n\n',
        'event:progress\ndata:{"message":"Looking',
        ' up the order"}\n\nevent:reply\ndata:{"reply":"Delivered."}\n\n',
      ]),
    );
    const events = [];

    await httpClient.postEventStream(
      '/agent/chat',
      { message: 'hi' },
      { onEvent: (name, data) => events.push([name, data]) },
    );

    expect(events).toEqual([
      ['progress', { message: 'Reading your message' }],
      ['progress', { message: 'Looking up the order' }],
      ['reply', { reply: 'Delivered.' }],
    ]);
    const options = fetchMock.mock.calls[0][1];
    expect(options.headers.Accept).toBe('text/event-stream');
    expect(options.headers.Authorization).toBe('Bearer my-token');
    expect(options.body).toBe('{"message":"hi"}');
  });

  it('turns an error event into an ApiError', async () => {
    fetchMock.mockResolvedValue(
      fakeEventStream([
        'event:progress\ndata:{"message":"Reading your message"}\n\n',
        'event:error\ndata:{"status":500,"code":"INTERNAL_ERROR","detail":"Failed.","correlationId":"abc-12345"}\n\n',
      ]),
    );

    const error = await httpClient
      .postEventStream('/agent/chat', {}, { onEvent: () => {} })
      .catch((caught) => caught);

    expect(error).toBeInstanceOf(ApiError);
    expect(error.message).toBe('Failed.');
    expect(error.code).toBe('INTERNAL_ERROR');
    expect(error.correlationId).toBe('abc-12345');
  });

  it('reports an error answer that comes instead of the stream', async () => {
    fetchMock.mockResolvedValue(fakeResponse(429, undefined));
    const onEvent = vi.fn();

    const error = await httpClient
      .postEventStream('/agent/chat', {}, { onEvent })
      .catch((caught) => caught);

    expect(error.code).toBe('HTTP_429');
    expect(error.message).toBe('Too many requests. Please wait a moment and try again.');
    expect(onEvent).not.toHaveBeenCalled();
  });
});
