import { useState } from 'react';
import { cancelAction, confirmAction } from '../../api/assistantApi.js';
import { formatDateTime, formatMoney } from '../../utils/formatters.js';
import Button from '../ui/Button.jsx';
import ErrorAlert from '../ui/ErrorAlert.jsx';
import Icon from '../ui/Icon.jsx';

/** The heading and button text for each kind of request the assistant can prepare (`action.type`). */
const ACTION_TEXTS = {
  REFUND_REQUEST: { title: 'Please confirm this refund request', confirmLabel: 'Confirm refund' },
  REPLACEMENT: { title: 'Please confirm this replacement', confirmLabel: 'Confirm replacement' },
  ORDER_CANCELLATION: {
    title: 'Please confirm this cancellation',
    confirmLabel: 'Confirm cancellation',
  },
};
const OTHER_ACTION_TEXT = { title: 'Please confirm this request', confirmLabel: 'Confirm' };

/**
 * A request the assistant prepared: a refund, the replacement of a delayed item, or an order cancellation.
 * Nothing is sent to the order service until the customer presses "Confirm". `onDone(message)` is called after
 * the customer confirmed or cancelled it.
 */
export default function PendingActionCard({ action, onDone }) {
  const [isSubmitting, setIsSubmitting] = useState(false);
  const [error, setError] = useState(null);

  async function handleConfirm() {
    setIsSubmitting(true);
    setError(null);
    try {
      const result = await confirmAction(action.actionId);
      onDone(result.message);
    } catch (confirmError) {
      setError(confirmError);
    } finally {
      setIsSubmitting(false);
    }
  }

  async function handleCancel() {
    setIsSubmitting(true);
    setError(null);
    try {
      await cancelAction(action.actionId);
      onDone('You cancelled the request. Nothing was changed.');
    } catch (cancelError) {
      setError(cancelError);
    } finally {
      setIsSubmitting(false);
    }
  }

  const texts = ACTION_TEXTS[action.type] || OTHER_ACTION_TEXT;
  const isRefund = action.type === 'REFUND_REQUEST';
  const expectedOutcome =
    action.expectedOutcome === 'AUTOMATIC'
      ? 'Expected to be paid back automatically.'
      : 'A supervisor will need to approve it.';

  return (
    <div className="ml-11 max-w-2xl space-y-3 rounded-2xl border border-amber-200 bg-amber-50 p-5 text-slate-800 shadow-xs">
      <p className="flex items-center gap-2 font-semibold text-amber-900">
        <Icon name="warning" className="size-5" />
        {texts.title}
      </p>
      {isRefund ? (
        <>
          <p>
            {action.productName} from order {action.orderNumber}:{' '}
            <strong>{formatMoney(action.amount, action.currency)}</strong>
          </p>
          <p>Reason: {action.reason}</p>
        </>
      ) : (
        // Written by the backend from the order and the offer, never by the AI model.
        <p>{action.description}</p>
      )}
      <p className="text-slate-600">
        {isRefund && `${expectedOutcome} `}This offer expires at {formatDateTime(action.expiresAt)}.
      </p>
      <ErrorAlert error={error} />
      <div className="flex gap-3">
        <Button variant="success" onClick={handleConfirm} disabled={isSubmitting}>
          {texts.confirmLabel}
        </Button>
        <Button variant="secondary" onClick={handleCancel} disabled={isSubmitting}>
          Cancel
        </Button>
      </div>
    </div>
  );
}
