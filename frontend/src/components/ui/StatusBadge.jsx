import { formatStatus } from '../../utils/formatters.js';

const GREEN = 'bg-emerald-50 text-emerald-700 ring-emerald-600/20';
const BLUE = 'bg-sky-50 text-sky-700 ring-sky-600/20';
const YELLOW = 'bg-amber-50 text-amber-700 ring-amber-600/20';
const RED = 'bg-red-50 text-red-700 ring-red-600/20';
const GRAY = 'bg-slate-100 text-slate-600 ring-slate-500/20';

// Colors for the statuses of orders, payments, refunds, approvals, users, products, AI budgets and
// escalated chats.
// Green = done well, blue = in progress, yellow = waiting for someone, red = failed or refused.
const STATUS_COLORS = {
  CREATED: BLUE,
  CONFIRMED: BLUE,
  PROCESSING: BLUE,
  SHIPPED: BLUE,
  DELIVERED: GREEN,
  CANCELLED: RED,
  REFUND_PENDING_APPROVAL: YELLOW,
  REFUNDED: GRAY,
  CAPTURED: GREEN,
  DECLINED: RED,
  FAILED: RED,
  PENDING: YELLOW,
  PENDING_APPROVAL: YELLOW,
  APPROVED: GREEN,
  REJECTED: RED,
  COMPLETED: GREEN,
  NOT_REQUESTED: GRAY,
  ENABLED: GREEN,
  DISABLED: RED,
  ACTIVE: GREEN,
  INACTIVE: GRAY,
  SUSPENDED: RED,
  OPEN: YELLOW,
  CLOSED: GRAY,
};

/** Example: <StatusBadge status="DELIVERED" /> shows a green "Delivered" label with a dot. */
export default function StatusBadge({ status }) {
  const colorClasses = STATUS_COLORS[status] || GRAY;
  return (
    <span
      className={`inline-flex items-center gap-1.5 rounded-full px-2.5 py-0.5 text-xs font-medium whitespace-nowrap ring-1 ring-inset ${colorClasses}`}
    >
      <span className="size-1.5 rounded-full bg-current" aria-hidden="true" />
      {formatStatus(status)}
    </span>
  );
}
