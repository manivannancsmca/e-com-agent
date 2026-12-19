import { useState } from 'react';
import { getRefundApprovals } from '../api/refundApi.js';
import ApprovalCard from '../components/approvals/ApprovalCard.jsx';
import Alert from '../components/ui/Alert.jsx';
import EmptyState from '../components/ui/EmptyState.jsx';
import ErrorAlert from '../components/ui/ErrorAlert.jsx';
import FilterChips from '../components/ui/FilterChips.jsx';
import LoadingSpinner from '../components/ui/LoadingSpinner.jsx';
import PageHeader from '../components/ui/PageHeader.jsx';
import Pagination from '../components/ui/Pagination.jsx';
import { APPROVAL_STATUSES } from '../constants.js';
import { useApiData } from '../hooks/useApiData.js';
import { formatStatus } from '../utils/formatters.js';

// One chip per status: Pending, Approved, Rejected.
const STATUS_OPTIONS = APPROVAL_STATUSES.map((status) => ({
  value: status,
  label: formatStatus(status),
}));

/** Supervisors and admins decide on refunds that the rules could not approve automatically. */
export default function RefundApprovalsPage() {
  const [status, setStatus] = useState('PENDING');
  const [page, setPage] = useState(0);
  const [successMessage, setSuccessMessage] = useState('');
  const {
    data: approvalPage,
    isLoading,
    error,
    reload,
  } = useApiData(() => getRefundApprovals({ status, page }), [status, page]);

  const approvals = approvalPage?.content || [];

  function handleStatusChange(newStatus) {
    setStatus(newStatus);
    setPage(0);
    setSuccessMessage('');
  }

  function handleDecision(message) {
    setSuccessMessage(message);
    reload(); // the decided request leaves the "Pending" list
  }

  return (
    <div className="space-y-6">
      <PageHeader
        title="Refund approvals"
        description="Approving pays the refund out immediately. Rejecting is final for that item."
      />

      <FilterChips
        label="Show"
        options={STATUS_OPTIONS}
        value={status}
        onChange={handleStatusChange}
      />

      {successMessage && <Alert type="success">{successMessage}</Alert>}
      <ErrorAlert error={error} />
      {isLoading && <LoadingSpinner />}

      {!isLoading && !error && approvals.length === 0 && (
        <EmptyState
          icon="checkCircle"
          title={`No ${formatStatus(status).toLowerCase()} requests`}
          text={status === 'PENDING' ? 'All caught up. New requests show up here.' : ''}
        />
      )}

      {!isLoading && approvals.length > 0 && (
        <div className="space-y-4">
          {approvals.map((approval) => (
            <ApprovalCard
              key={approval.approvalId}
              approval={approval}
              onDecision={handleDecision}
            />
          ))}
        </div>
      )}

      <Pagination page={page} totalPages={approvalPage?.totalPages || 0} onPageChange={setPage} />
    </div>
  );
}
