import { useState } from 'react';
import { getEscalations } from '../api/assistantApi.js';
import EscalationCard from '../components/escalations/EscalationCard.jsx';
import EmptyState from '../components/ui/EmptyState.jsx';
import ErrorAlert from '../components/ui/ErrorAlert.jsx';
import FilterChips from '../components/ui/FilterChips.jsx';
import LoadingSpinner from '../components/ui/LoadingSpinner.jsx';
import PageHeader from '../components/ui/PageHeader.jsx';
import Pagination from '../components/ui/Pagination.jsx';
import { ESCALATION_STATUSES } from '../constants.js';
import { useApiData } from '../hooks/useApiData.js';
import { formatStatus } from '../utils/formatters.js';

// One chip per status: Open, Closed.
const STATUS_OPTIONS = ESCALATION_STATUSES.map((status) => ({
  value: status,
  label: formatStatus(status),
}));

/** Supervisors and admins answer the chats that the AI assistant handed to a person. */
export default function EscalationsPage() {
  const [status, setStatus] = useState('OPEN');
  const [page, setPage] = useState(0);
  const {
    data: escalationPage,
    isLoading,
    error,
  } = useApiData(() => getEscalations({ status, page }), [status, page]);

  const escalations = escalationPage?.content || [];

  function handleStatusChange(newStatus) {
    setStatus(newStatus);
    setPage(0);
  }

  return (
    <div className="space-y-6">
      <PageHeader
        title="Escalations"
        description="Chats the AI assistant handed to a person. Open cases are listed oldest first, so the customer who has waited longest is at the top."
      />

      <FilterChips
        label="Show"
        options={STATUS_OPTIONS}
        value={status}
        onChange={handleStatusChange}
      />

      <ErrorAlert error={error} />
      {isLoading && <LoadingSpinner />}

      {!isLoading && !error && escalations.length === 0 && (
        <EmptyState
          icon="checkCircle"
          title={`No ${formatStatus(status).toLowerCase()} cases`}
          text={status === 'OPEN' ? 'All caught up. New cases show up here.' : ''}
        />
      )}

      {!isLoading && escalations.length > 0 && (
        <div className="space-y-4">
          {escalations.map((escalation) => (
            <EscalationCard key={escalation.escalationId} escalation={escalation} />
          ))}
        </div>
      )}

      <Pagination page={page} totalPages={escalationPage?.totalPages || 0} onPageChange={setPage} />
    </div>
  );
}
