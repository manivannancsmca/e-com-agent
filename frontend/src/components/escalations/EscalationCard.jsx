import { ESCALATION_REASONS } from '../../constants.js';
import { formatCount, formatDateTime, formatStatus } from '../../utils/formatters.js';
import ButtonLink from '../ui/ButtonLink.jsx';
import Card from '../ui/Card.jsx';
import StatusBadge from '../ui/StatusBadge.jsx';

/** One chat the AI assistant handed to a person, in the list: who, why, what they wrote, and a link to it. */
export default function EscalationCard({ escalation }) {
  const isOpen = escalation.status === 'OPEN';

  return (
    <Card className="space-y-4">
      <div className="flex flex-wrap items-start justify-between gap-4">
        <div>
          <div className="flex flex-wrap items-center gap-3">
            <h2 className="text-lg font-semibold text-slate-900">{escalation.escalationId}</h2>
            <StatusBadge status={escalation.status} />
          </div>
          <p className="mt-1 text-sm text-slate-500">
            Customer #{escalation.customerId} &middot; opened {formatDateTime(escalation.createdAt)}
            {escalation.closedAt && ` · closed ${formatDateTime(escalation.closedAt)}`}
          </p>
        </div>
        <ButtonLink
          to={`/escalations/${escalation.escalationId}`}
          variant={isOpen ? 'primary' : 'secondary'}
        >
          {isOpen ? 'Read and reply' : 'View'}
        </ButtonLink>
      </div>

      <p className="text-sm text-slate-700">
        <span className="font-medium">Why: </span>
        {ESCALATION_REASONS[escalation.reason] || formatStatus(escalation.reason)}
      </p>

      {escalation.customerMessage && (
        <blockquote className="max-w-3xl border-l-4 border-slate-200 pl-4 text-slate-900 italic">
          {escalation.customerMessage}
        </blockquote>
      )}

      <p className="text-xs text-slate-500">
        {formatCount(escalation.replyCount, 'reply', 'replies')} sent to the customer
      </p>
    </Card>
  );
}
