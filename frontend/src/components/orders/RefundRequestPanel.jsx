import { useState } from 'react';
import { checkRefundEligibility, requestRefund } from '../../api/refundApi.js';
import { MAX_REFUND_REASON_LENGTH } from '../../constants.js';
import { useApiData } from '../../hooks/useApiData.js';
import { formatDate, formatMoney, formatStatus } from '../../utils/formatters.js';
import Alert from '../ui/Alert.jsx';
import Button from '../ui/Button.jsx';
import ErrorAlert from '../ui/ErrorAlert.jsx';
import LoadingSpinner from '../ui/LoadingSpinner.jsx';
import TextArea from '../ui/TextArea.jsx';

const CAN_REQUEST_OUTCOMES = ['ELIGIBLE_AUTOMATIC', 'ELIGIBLE_NEEDS_SUPERVISOR'];

/**
 * Refund form for one order line. It first asks the backend whether the line can be refunded
 * (this changes nothing), shows the answer, and only then lets the customer send the request.
 */
export default function RefundRequestPanel({ orderNumber, sku, onClose, onRefundRequested }) {
  const [reason, setReason] = useState('');
  const [isSubmitting, setIsSubmitting] = useState(false);
  const [submitError, setSubmitError] = useState(null);
  const {
    data: eligibility,
    isLoading,
    error,
  } = useApiData(() => checkRefundEligibility(orderNumber, sku), [orderNumber, sku]);

  async function handleSubmit(event) {
    event.preventDefault();
    setIsSubmitting(true);
    setSubmitError(null);
    try {
      const refund = await requestRefund(orderNumber, { sku, reason: reason.trim() });
      onRefundRequested(describeRefund(refund));
    } catch (requestError) {
      setSubmitError(requestError);
    } finally {
      setIsSubmitting(false);
    }
  }

  const canRequest = eligibility && CAN_REQUEST_OUTCOMES.includes(eligibility.outcome);

  return (
    <div className="space-y-4 rounded-xl border border-slate-200 bg-slate-50 p-5">
      <h3 className="font-semibold text-slate-900">Refund for {eligibility?.productName || sku}</h3>

      {isLoading && <LoadingSpinner message="Checking whether this item can be refunded..." />}
      <ErrorAlert error={error} />
      {eligibility && <EligibilityMessage eligibility={eligibility} />}

      {canRequest ? (
        <form onSubmit={handleSubmit} className="space-y-4">
          <TextArea
            id="refund-reason"
            label="Why do you want a refund?"
            rows={3}
            maxLength={MAX_REFUND_REASON_LENGTH}
            value={reason}
            onChange={(event) => setReason(event.target.value)}
            required
          />
          <ErrorAlert error={submitError} />
          <div className="flex gap-3">
            <Button type="submit" disabled={isSubmitting}>
              {isSubmitting ? 'Sending...' : 'Request refund'}
            </Button>
            <Button variant="secondary" onClick={onClose}>
              Cancel
            </Button>
          </div>
        </form>
      ) : (
        <Button variant="secondary" onClick={onClose} disabled={isLoading}>
          Close
        </Button>
      )}
    </div>
  );
}

/** Explains the backend's eligibility answer in plain words. */
function EligibilityMessage({ eligibility }) {
  const amount = formatMoney(eligibility.amount, eligibility.currency);
  const lastDay = eligibility.lastDayToRequest
    ? ` You can ask until ${formatDate(eligibility.lastDayToRequest)}.`
    : '';

  switch (eligibility.outcome) {
    case 'ELIGIBLE_AUTOMATIC':
      return (
        <Alert type="success">
          You can get a refund of {amount}. It will be paid back automatically.{lastDay}
        </Alert>
      );
    case 'ELIGIBLE_NEEDS_SUPERVISOR':
      return (
        <Alert type="warning">
          You can request a refund of {amount}. A supervisor must approve it first.{lastDay}
          <ReasonList reasons={eligibility.reasons} />
        </Alert>
      );
    case 'ALREADY_REQUESTED':
      return (
        <Alert type="info">
          A refund was already requested for this item (status:{' '}
          {formatStatus(eligibility.existingRefundStatus)}).
        </Alert>
      );
    default:
      return (
        <Alert type="error">
          This item cannot be refunded.
          <ReasonList reasons={eligibility.reasons} />
        </Alert>
      );
  }
}

function ReasonList({ reasons }) {
  if (!reasons || reasons.length === 0) {
    return null;
  }
  return (
    <ul className="mt-2 list-disc pl-5">
      {reasons.map((reason) => (
        <li key={reason.code}>{reason.message}</li>
      ))}
    </ul>
  );
}

/** A short sentence about the refund the backend created. */
function describeRefund(refund) {
  const amount = formatMoney(refund.amount, refund.currency);
  switch (refund.status) {
    case 'COMPLETED':
      return `Your refund of ${amount} has been paid back.`;
    case 'PENDING_APPROVAL':
      return `Your refund request of ${amount} was sent to a supervisor for approval.`;
    case 'FAILED':
      return 'The refund was approved but the payment failed. Our team will contact you.';
    default:
      return `Your refund request was received (status: ${formatStatus(refund.status)}).`;
  }
}
