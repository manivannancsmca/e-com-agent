import { useState } from 'react';
import { useParams } from 'react-router';
import { getEscalation } from '../api/assistantApi.js';
import ChatMessage from '../components/assistant/ChatMessage.jsx';
import EscalationReplyForm from '../components/escalations/EscalationReplyForm.jsx';
import Alert from '../components/ui/Alert.jsx';
import BackLink from '../components/ui/BackLink.jsx';
import Card from '../components/ui/Card.jsx';
import DetailItem from '../components/ui/DetailItem.jsx';
import ErrorAlert from '../components/ui/ErrorAlert.jsx';
import LoadingSpinner from '../components/ui/LoadingSpinner.jsx';
import PageHeader from '../components/ui/PageHeader.jsx';
import StatusBadge from '../components/ui/StatusBadge.jsx';
import { ESCALATION_REASONS } from '../constants.js';
import { useApiData } from '../hooks/useApiData.js';
import { formatDateTime, formatStatus } from '../utils/formatters.js';

/** "orderNumber: ORD-1001, sku: SKU-1" from the arguments the assistant gave a tool. */
function formatArguments(toolArguments) {
  return Object.entries(toolArguments || {})
    .filter(([, value]) => value !== null && value !== '')
    .map(([name, value]) => `${name}: ${value}`)
    .join(', ');
}

/**
 * SUPERVISOR or ADMIN: one chat the AI assistant handed to a person. Shows a copy of the chat, what the
 * assistant tried and the replies sent, and lets staff reply to the customer and close the case.
 */
export default function EscalationDetailsPage() {
  const { escalationId } = useParams(); // from the URL: /escalations/:escalationId
  const [successMessage, setSuccessMessage] = useState('');
  const {
    data: escalation,
    isLoading,
    error,
    reload,
  } = useApiData(() => getEscalation(escalationId), [escalationId]);

  function handleSaved(message) {
    setSuccessMessage(message);
    reload(); // show the new reply, and the new status after closing
  }

  if (isLoading && !escalation) {
    return <LoadingSpinner />;
  }
  if (error) {
    return (
      <div className="space-y-6">
        <BackLink to="/escalations">Back to the escalations</BackLink>
        <ErrorAlert error={error} />
      </div>
    );
  }

  const isOpen = escalation.status === 'OPEN';

  return (
    <div className="space-y-6">
      <BackLink to="/escalations">Back to the escalations</BackLink>

      <PageHeader
        title={`Case ${escalation.escalationId}`}
        badge={<StatusBadge status={escalation.status} />}
        description={ESCALATION_REASONS[escalation.reason] || formatStatus(escalation.reason)}
      />

      {successMessage && <Alert type="success">{successMessage}</Alert>}

      <Card className="space-y-5">
        <dl className="grid grid-cols-2 gap-4 rounded-xl bg-slate-50 p-4 md:grid-cols-4">
          <DetailItem label="Customer ID">{escalation.customerId}</DetailItem>
          <DetailItem label="Opened">{formatDateTime(escalation.createdAt)}</DetailItem>
          <DetailItem label="Status">{formatStatus(escalation.status)}</DetailItem>
          <DetailItem label="Closed">
            {escalation.closedAt
              ? `${formatDateTime(escalation.closedAt)} by user #${escalation.closedBy}`
              : '-'}
          </DetailItem>
        </dl>
        {escalation.customerMessage && (
          <div className="max-w-3xl">
            <p className="text-sm font-medium text-slate-700">Message that opened the case</p>
            <blockquote className="mt-2 border-l-4 border-slate-200 pl-4 text-slate-900 italic">
              {escalation.customerMessage}
            </blockquote>
          </div>
        )}
      </Card>

      <Card className="space-y-4">
        <div>
          <h2 className="text-lg font-semibold text-slate-900">Conversation</h2>
          <p className="mt-1 text-sm text-slate-600">
            A copy of the chat when it was handed over. The customer&apos;s messages are their own
            words and are not verified.
          </p>
        </div>
        {escalation.conversation.length === 0 ? (
          <p className="text-sm text-slate-500">No copy of the chat was saved.</p>
        ) : (
          <div className="space-y-4 rounded-xl bg-slate-50 p-4">
            {escalation.conversation.map((line, index) => (
              <ChatMessage
                key={index}
                message={{
                  role: line.role === 'CUSTOMER' ? 'user' : 'assistant',
                  text: line.text,
                  at: line.sentAt,
                }}
              />
            ))}
          </div>
        )}
      </Card>

      <Card className="space-y-4">
        <div>
          <h2 className="text-lg font-semibold text-slate-900">What the assistant tried</h2>
          <p className="mt-1 text-sm text-slate-600">
            The tools the assistant used for the message that opened the case, in order.
          </p>
        </div>
        {escalation.assistantSteps.length === 0 ? (
          <p className="text-sm text-slate-500">The assistant used no tools for that message.</p>
        ) : (
          <ol className="list-decimal space-y-2 pl-5 text-sm text-slate-900">
            {escalation.assistantSteps.map((step, index) => (
              <li key={index}>
                <span className="font-mono">{step.tool}</span>
                {formatArguments(step.arguments) && (
                  <span className="text-slate-600"> ({formatArguments(step.arguments)})</span>
                )}
                {' → '}
                <span className={step.outcome === 'OK' ? 'text-emerald-700' : 'text-red-700'}>
                  {formatStatus(step.outcome)}
                </span>
              </li>
            ))}
          </ol>
        )}
      </Card>

      <Card className="space-y-4">
        <h2 className="text-lg font-semibold text-slate-900">Replies sent to the customer</h2>
        {escalation.replies.length === 0 ? (
          <p className="text-sm text-slate-500">No reply yet.</p>
        ) : (
          <ul className="space-y-3">
            {escalation.replies.map((reply, index) => (
              <li key={index} className="rounded-xl bg-slate-50 p-4 text-sm">
                {/* whitespace-pre-line keeps the line breaks the supervisor typed */}
                <p className="max-w-3xl text-base whitespace-pre-line text-slate-900">
                  {reply.message}
                </p>
                <p className="mt-2 text-xs text-slate-500">
                  Sent {formatDateTime(reply.repliedAt)} by user #{reply.repliedBy}
                </p>
              </li>
            ))}
          </ul>
        )}
      </Card>

      {isOpen && (
        <EscalationReplyForm escalationId={escalation.escalationId} onSaved={handleSaved} />
      )}
    </div>
  );
}
