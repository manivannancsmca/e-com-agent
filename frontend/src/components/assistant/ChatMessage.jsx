import { formatDateTime, formatDuration, formatNumber } from '../../utils/formatters.js';
import AssistantAvatar from './AssistantAvatar.jsx';

/**
 * One chat bubble: the customer's on the right in the brand color, the assistant's on the left in white,
 * next to the assistant's icon.
 * `message` is { role, text, at }. An answer of the assistant also has `usage` (its tokens) and `latencyMs` (how long it
 * took), shown at the bottom of the bubble.
 */
export default function ChatMessage({ message }) {
  const isFromCustomer = message.role === 'user';

  return (
    <div className={`flex items-end gap-3 ${isFromCustomer ? 'justify-end' : 'justify-start'}`}>
      {!isFromCustomer && <AssistantAvatar />}
      <div
        className={`max-w-[80%] rounded-2xl px-4 py-2.5 shadow-xs xl:max-w-2xl ${
          isFromCustomer
            ? 'rounded-br-md bg-brand-600 text-white'
            : 'rounded-bl-md border border-slate-200 bg-white text-slate-800'
        }`}
      >
        {/* Shown as plain text (never as HTML), so a message can never run code on the page. */}
        <p className="leading-relaxed whitespace-pre-wrap">{message.text}</p>
        <p className={`mt-1 text-[11px] ${isFromCustomer ? 'text-brand-100' : 'text-slate-400'}`}>
          {formatDateTime(message.at)}
        </p>
        {!isFromCustomer && <AnswerStats usage={message.usage} latencyMs={message.latencyMs} />}
      </div>
    </div>
  );
}

/**
 * The tokens an answer used and how long it took, to judge the quality of the AI chat. The backend measures both.
 * Shows nothing for a text the AI model did not write, such as "You cancelled the request".
 */
function AnswerStats({ usage, latencyMs }) {
  if (!latencyMs) {
    return null;
  }

  return (
    <p className="mt-2 flex flex-wrap gap-x-4 gap-y-1 border-t border-slate-100 pt-2 text-xs text-slate-500">
      {/* No tokens are known when the model did not finish its answer */}
      {usage?.totalTokens > 0 && (
        <span>
          Tokens:{' '}
          <span className="font-semibold text-slate-700">{formatNumber(usage.totalTokens)}</span> (
          {formatNumber(usage.inputTokens)} input, {formatNumber(usage.outputTokens)} output)
        </span>
      )}
      <span>
        Response time:{' '}
        <span className="font-semibold text-slate-700">{formatDuration(latencyMs)}</span>
      </span>
    </p>
  );
}
