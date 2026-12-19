import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { sendChatMessage } from './assistantApi.js';

vi.mock('../config.js', () => ({
  config: { apiBaseUrl: '/api/v1', apiTimeoutMs: 1000, chatTimeoutMs: 1000 },
}));
vi.mock('../utils/tokenStorage.js', () => ({
  getAccessToken: vi.fn(() => 'my-token'),
  clearSession: vi.fn(),
}));

/** Builds a fake server-sent-events answer with the given text. */
function fakeEventStream(text) {
  return new Response(text, { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
}

describe('sendChatMessage', () => {
  let fetchMock;

  beforeEach(() => {
    fetchMock = vi.fn();
    vi.stubGlobal('fetch', fetchMock);
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('passes on what the assistant is doing and returns its answer', async () => {
    fetchMock.mockResolvedValue(
      fakeEventStream(
        'event:progress\ndata:{"step":"THINKING","tool":null,"message":"Reading your message"}\n\n' +
          'event:progress\ndata:{"step":"TOOL","tool":"getOrderDetails","message":"Looking up the order"}\n\n' +
          'event:reply\ndata:{"status":"ANSWERED","reply":"It was delivered.","pendingActions":[]}\n\n',
      ),
    );
    const onProgress = vi.fn();

    const answer = await sendChatMessage('session-1234', 'Where is ORD-1001?', onProgress);

    expect(answer.reply).toBe('It was delivered.');
    expect(onProgress.mock.calls).toEqual([['Reading your message'], ['Looking up the order']]);
    expect(fetchMock.mock.calls[0][0]).toBe('/api/v1/agent/chat');
  });

  it('reports a stream that ends without an answer', async () => {
    fetchMock.mockResolvedValue(
      fakeEventStream('event:progress\ndata:{"message":"Reading your message"}\n\n'),
    );

    const error = await sendChatMessage('session-1234', 'Hi', () => {}).catch((caught) => caught);

    expect(error.code).toBe('STREAM_INTERRUPTED');
  });
});
