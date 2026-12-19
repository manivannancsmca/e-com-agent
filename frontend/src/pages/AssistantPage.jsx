import { useEffect, useRef, useState } from 'react';
import {
  deleteChatSession,
  getChatHistory,
  getMyAiUsage,
  sendChatMessage,
} from '../api/assistantApi.js';
import AssistantAvatar from '../components/assistant/AssistantAvatar.jsx';
import ChatMessage from '../components/assistant/ChatMessage.jsx';
import MyAiUsage from '../components/assistant/MyAiUsage.jsx';
import PendingActionCard from '../components/assistant/PendingActionCard.jsx';
import Alert from '../components/ui/Alert.jsx';
import Button from '../components/ui/Button.jsx';
import Card from '../components/ui/Card.jsx';
import ErrorAlert from '../components/ui/ErrorAlert.jsx';
import Icon from '../components/ui/Icon.jsx';
import LoadingSpinner from '../components/ui/LoadingSpinner.jsx';
import PageHeader from '../components/ui/PageHeader.jsx';
import TextArea from '../components/ui/TextArea.jsx';
import { MAX_CHAT_MESSAGE_LENGTH } from '../constants.js';
import { useAuth } from '../context/AuthContext.jsx';
import { useApiData } from '../hooks/useApiData.js';
import { getChatSessionId, startNewChatSession } from '../utils/chatSession.js';

// Shown in an empty conversation. Clicking one puts it in the message box.
const SUGGESTED_QUESTIONS = [
  'Where is my order ORD-1001?',
  'Can I return the mouse from ORD-1001?',
  'How long does a refund take?',
];

/** Chat with the AI assistant about orders, returns and refunds. */
export default function AssistantPage() {
  const { user } = useAuth();
  const [sessionId, setSessionId] = useState(() => getChatSessionId(user.id));
  const [newMessages, setNewMessages] = useState([]); // messages sent and received on this visit
  const [pendingActions, setPendingActions] = useState([]); // refunds, replacements, cancellations waiting for confirmation
  const [draft, setDraft] = useState('');
  const [isSending, setIsSending] = useState(false);
  const [progress, setProgress] = useState(''); // what the assistant is doing, e.g. "Looking up the order"
  const [error, setError] = useState(null);
  const endOfMessagesRef = useRef(null);

  // Earlier messages of this conversation. The server keeps them, so they survive a page refresh.
  const {
    data: history,
    isLoading: isLoadingHistory,
    error: historyError,
  } = useApiData(() => getChatHistory(sessionId), [sessionId]);

  // The customer's AI usage and limits. Loaded again after every message (see handleSend).
  const {
    data: usage,
    error: usageError,
    reload: reloadUsage,
  } = useApiData(() => getMyAiUsage(), []);

  const messages = [...(history?.messages || []), ...newMessages];
  const firstName = user.fullName.split(' ')[0];

  // Scroll down to the newest message whenever one is added.
  useEffect(() => {
    endOfMessagesRef.current?.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
  }, [messages.length, isSending]);

  /** `stats` is for answers of the AI model: { usage, latencyMs }, its tokens and how long it took. */
  function addMessage(role, text, stats = {}) {
    setNewMessages((current) => [
      ...current,
      { role, text, at: new Date().toISOString(), ...stats },
    ]);
  }

  async function handleSend(event) {
    event.preventDefault();
    const text = draft.trim();
    if (!text || isSending) {
      return;
    }

    // Show the customer's message right away; the answer can take a minute.
    const customerMessage = { role: 'user', text, at: new Date().toISOString() };
    setNewMessages((current) => [...current, customerMessage]);
    setDraft('');
    setIsSending(true);
    setProgress('Sending your message');
    setError(null);

    try {
      const answer = await sendChatMessage(sessionId, text, setProgress);
      addMessage('assistant', answer.reply, { usage: answer.usage, latencyMs: answer.latencyMs });
      setPendingActions((current) => [...current, ...(answer.pendingActions || [])]);
    } catch (sendError) {
      // The message was not answered: take it out of the list and put it back in the text box.
      setNewMessages((current) => current.filter((message) => message !== customerMessage));
      setDraft(text);
      setError(sendError);
    } finally {
      setIsSending(false);
      reloadUsage(); // show the new totals, or the limit that was reached
    }
  }

  /** Enter sends the message; Shift+Enter starts a new line. */
  function handleKeyDown(event) {
    if (event.key === 'Enter' && !event.shiftKey) {
      event.preventDefault();
      event.currentTarget.form.requestSubmit();
    }
  }

  function handleActionDone(actionId, message) {
    setPendingActions((current) => current.filter((action) => action.actionId !== actionId));
    addMessage('assistant', message);
  }

  function handleNewConversation() {
    // Ask the server to forget the old conversation. Not critical, so we do not wait or show errors.
    deleteChatSession(sessionId).catch(() => {});
    setSessionId(startNewChatSession(user.id));
    setNewMessages([]);
    setPendingActions([]);
    setError(null);
  }

  return (
    <div className="space-y-6">
      <PageHeader
        title="AI assistant"
        description="Ask about your orders, returns and refunds. Refunds are only sent after you confirm them."
        actions={
          <Button variant="secondary" onClick={handleNewConversation} disabled={isSending}>
            <Icon name="plus" className="size-4" />
            New conversation
          </Button>
        }
      />

      {usage?.status === 'SUSPENDED' && (
        <Alert type="warning">
          The AI assistant is not available for your account. Please contact customer support.
        </Alert>
      )}

      <Card padded={false} className="overflow-hidden">
        {/* The conversation */}
        <div className="h-[60vh] space-y-4 overflow-y-auto bg-slate-50/70 p-4 sm:p-6">
          {isLoadingHistory && <LoadingSpinner message="Loading conversation..." />}
          <ErrorAlert error={historyError} />

          {!isLoadingHistory && messages.length === 0 && (
            <div className="flex h-full flex-col items-center justify-center text-center">
              <span className="flex size-14 items-center justify-center rounded-2xl bg-linear-to-br from-brand-500 to-violet-600 text-white shadow-md">
                <Icon name="sparkles" className="size-7" />
              </span>
              <h2 className="mt-4 text-lg font-semibold text-slate-900">
                Hi {firstName}, how can I help you today?
              </h2>
              <p className="mt-1 text-sm text-slate-500">Pick a question or write your own.</p>
              <div className="mt-6 flex flex-wrap justify-center gap-2">
                {SUGGESTED_QUESTIONS.map((question) => (
                  <button
                    key={question}
                    type="button"
                    onClick={() => setDraft(question)}
                    className="rounded-full bg-white px-4 py-2 text-sm text-slate-700 shadow-xs ring-1 ring-slate-200 transition ring-inset hover:text-brand-700 hover:ring-brand-300"
                  >
                    {question}
                  </button>
                ))}
              </div>
            </div>
          )}

          {messages.map((message, index) => (
            // Messages are only ever added at the end, so the position is a stable key.
            <ChatMessage key={index} message={message} />
          ))}

          {pendingActions.map((action) => (
            <PendingActionCard
              key={action.actionId}
              action={action}
              onDone={(message) => handleActionDone(action.actionId, message)}
            />
          ))}

          {/* "Typing": three bouncing dots while the answer is on its way */}
          {isSending && (
            <div role="status" className="flex items-end gap-3">
              <AssistantAvatar />
              <div className="rounded-2xl rounded-bl-md border border-slate-200 bg-white px-4 py-3 shadow-xs">
                <div className="flex items-center gap-1" aria-hidden="true">
                  <span className="size-2 animate-bounce rounded-full bg-slate-400 [animation-delay:-0.3s]" />
                  <span className="size-2 animate-bounce rounded-full bg-slate-400 [animation-delay:-0.15s]" />
                  <span className="size-2 animate-bounce rounded-full bg-slate-400" />
                </div>
                <p className="mt-2 text-xs text-slate-500">{progress}... This can take a minute.</p>
              </div>
            </div>
          )}
          <div ref={endOfMessagesRef} />
        </div>

        {/* The message box */}
        <div className="border-t border-slate-200 bg-white p-4">
          <ErrorAlert error={error} className="mb-3" />
          {/* items-stretch: the Send button is always as tall as the text box next to it */}
          <form onSubmit={handleSend} className="flex items-stretch gap-3">
            <TextArea
              id="chat-message"
              label="Your message"
              hideLabel
              rows={2}
              placeholder="Write a message... (Enter sends, Shift+Enter starts a new line)"
              maxLength={MAX_CHAT_MESSAGE_LENGTH}
              value={draft}
              onChange={(event) => setDraft(event.target.value)}
              onKeyDown={handleKeyDown}
              disabled={isSending}
              className="flex-1"
            />
            <Button type="submit" disabled={isSending || !draft.trim()} aria-label="Send">
              <Icon name="send" className="size-5" />
              <span className="hidden sm:inline">Send</span>
            </Button>
          </form>
        </div>
      </Card>

      <MyAiUsage usage={usage} error={usageError} />
    </div>
  );
}
