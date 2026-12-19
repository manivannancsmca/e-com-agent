import { useState } from 'react';
import { closeEscalation, replyToEscalation } from '../../api/assistantApi.js';
import { MAX_ESCALATION_REPLY_LENGTH } from '../../constants.js';
import Button from '../ui/Button.jsx';
import Card from '../ui/Card.jsx';
import ErrorAlert from '../ui/ErrorAlert.jsx';
import Icon from '../ui/Icon.jsx';
import TextArea from '../ui/TextArea.jsx';

/**
 * Answers an open case: send a reply (the case stays open), send a reply and close the case, or close it
 * without a reply. `onSaved(message)` is called after each of them, with a sentence for the success message.
 */
export default function EscalationReplyForm({ escalationId, onSaved }) {
  const [message, setMessage] = useState('');
  const [isSubmitting, setIsSubmitting] = useState(false);
  const [error, setError] = useState(null);

  async function sendReply(close) {
    // The backend requires a reply, so we check it here first and save the user a round trip.
    if (!message.trim()) {
      setError(new Error('Please write a reply first. The customer will see it.'));
      return;
    }
    setIsSubmitting(true);
    setError(null);
    try {
      await replyToEscalation(escalationId, { message: message.trim(), close });
      setMessage('');
      onSaved(
        close
          ? 'Your reply was sent to the customer and the case is closed.'
          : 'Your reply was sent to the customer. The case stays open.',
      );
    } catch (replyError) {
      setError(replyError);
    } finally {
      setIsSubmitting(false);
    }
  }

  async function handleCloseWithoutReply() {
    if (!window.confirm('Close this case without a reply? The customer is not told.')) {
      return;
    }
    setIsSubmitting(true);
    setError(null);
    try {
      await closeEscalation(escalationId);
      onSaved('The case was closed. The customer was not notified.');
    } catch (closeError) {
      setError(closeError);
    } finally {
      setIsSubmitting(false);
    }
  }

  return (
    <Card className="space-y-4">
      <div>
        <h2 className="text-lg font-semibold text-slate-900">Reply to the customer</h2>
        <p className="mt-1 text-sm text-slate-600">
          The customer gets your reply as a notification, exactly as you write it. They cannot
          answer it there; if they need more help, they ask the assistant again.
        </p>
      </div>

      <TextArea
        id="escalation-reply"
        label="Your reply"
        rows={5}
        maxLength={MAX_ESCALATION_REPLY_LENGTH}
        value={message}
        onChange={(event) => setMessage(event.target.value)}
      />
      <ErrorAlert error={error} />

      <div className="flex flex-wrap gap-3">
        <Button onClick={() => sendReply(false)} disabled={isSubmitting}>
          <Icon name="send" className="size-4" />
          Send reply
        </Button>
        <Button variant="success" onClick={() => sendReply(true)} disabled={isSubmitting}>
          <Icon name="check" className="size-4" />
          Send reply and close
        </Button>
        <Button variant="ghost" onClick={handleCloseWithoutReply} disabled={isSubmitting}>
          Close without reply
        </Button>
      </div>
    </Card>
  );
}
