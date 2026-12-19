import { useState } from 'react';
import { Link } from 'react-router';
import { approveRefund, rejectRefund } from '../../api/refundApi.js';
import { formatDateTime, formatMoney, formatStatus } from '../../utils/formatters.js';
import Button from '../ui/Button.jsx';
import Card from '../ui/Card.jsx';
import DetailItem from '../ui/DetailItem.jsx';
import ErrorAlert from '../ui/ErrorAlert.jsx';
import Icon from '../ui/Icon.jsx';
import StatusBadge from '../ui/StatusBadge.jsx';
import TextArea from '../ui/TextArea.jsx';

/** One refund that waits for (or got) a supervisor's decision. Pending ones get Approve and Reject. */
export default function ApprovalCard({ approval, onDecision }) {
  const [comment, setComment] = useState('');
  const [isSubmitting, setIsSubmitting] = useState(false);
  const [error, setError] = useState(null);

  const isPending = approval.status === 'PENDING';
  const amount = formatMoney(approval.amount, approval.currency);

  async function handleApprove() {
    setIsSubmitting(true);
    setError(null);
    try {
      const refund = await approveRefund(approval.approvalId, comment.trim());
      onDecision(
        `Approved the refund of ${amount} for order ${approval.orderNumber} ` +
          `(refund status: ${formatStatus(refund.status)}).`,
      );
    } catch (approveError) {
      setError(approveError);
    } finally {
      setIsSubmitting(false);
    }
  }

  async function handleReject() {
    // The backend requires a reason, so we check it here first and save the user a round trip.
    if (!comment.trim()) {
      setError(new Error('Please write a reason for the rejection. The customer will see it.'));
      return;
    }
    setIsSubmitting(true);
    setError(null);
    try {
      await rejectRefund(approval.approvalId, comment.trim());
      onDecision(`Rejected the refund of ${amount} for order ${approval.orderNumber}.`);
    } catch (rejectError) {
      setError(rejectError);
    } finally {
      setIsSubmitting(false);
    }
  }

  return (
    <Card className="space-y-5">
      <div className="flex flex-wrap items-start justify-between gap-4">
        <div>
          <div className="flex flex-wrap items-center gap-3">
            <h2 className="text-lg font-semibold text-slate-900">
              {approval.productName || approval.sku}
            </h2>
            <StatusBadge status={approval.status} />
          </div>
          <p className="mt-1 text-sm text-slate-500">
            Order{' '}
            <Link
              to={`/orders/${approval.orderNumber}`}
              className="font-medium text-brand-600 hover:text-brand-800"
            >
              {approval.orderNumber}
            </Link>{' '}
            &middot; {approval.approvalId}
          </p>
        </div>
        <p className="text-2xl font-bold text-slate-900">{amount}</p>
      </div>

      <dl className="grid grid-cols-2 gap-4 rounded-xl bg-slate-50 p-4 md:grid-cols-4">
        <DetailItem label="Customer ID">{approval.customerId}</DetailItem>
        <DetailItem label="Requested">{formatDateTime(approval.requestedAt)}</DetailItem>
        <DetailItem label="Category">{approval.categoryCode || '-'}</DetailItem>
        <DetailItem label="Refund status">{formatStatus(approval.refundStatus)}</DetailItem>
      </dl>

      <div className="grid gap-5 md:grid-cols-2">
        <div className="text-sm">
          <p className="font-medium text-slate-700">Customer&apos;s reason</p>
          <blockquote className="mt-2 border-l-4 border-slate-200 pl-4 text-slate-900 italic">
            {approval.customerReason}
          </blockquote>
        </div>

        {approval.reviewReasons.length > 0 && (
          <div className="text-sm">
            <p className="flex items-center gap-1.5 font-medium text-slate-700">
              <Icon name="warning" className="size-4 text-amber-500" />
              Why a supervisor must decide
            </p>
            <ul className="mt-2 list-disc space-y-1 pl-5 text-slate-900">
              {approval.reviewReasons.map((reviewReason) => (
                <li key={reviewReason}>{formatStatus(reviewReason)}</li>
              ))}
            </ul>
            {approval.reviewNote && <p className="mt-2 text-slate-500">{approval.reviewNote}</p>}
          </div>
        )}
      </div>

      {!isPending && (
        <p className="rounded-xl bg-slate-50 p-4 text-sm text-slate-600">
          {formatStatus(approval.status)} on {formatDateTime(approval.decidedAt)}
          {approval.decisionComment && `: "${approval.decisionComment}"`}
        </p>
      )}

      {isPending && (
        <div className="space-y-3 border-t border-slate-100 pt-5">
          <TextArea
            id={`comment-${approval.approvalId}`}
            label="Comment (optional when approving, required when rejecting)"
            rows={2}
            maxLength={300}
            value={comment}
            onChange={(event) => setComment(event.target.value)}
          />
          <ErrorAlert error={error} />
          <div className="flex flex-wrap gap-3">
            <Button variant="success" onClick={handleApprove} disabled={isSubmitting}>
              <Icon name="check" className="size-4" />
              Approve and pay out
            </Button>
            <Button variant="danger" onClick={handleReject} disabled={isSubmitting}>
              Reject
            </Button>
          </div>
        </div>
      )}
    </Card>
  );
}
