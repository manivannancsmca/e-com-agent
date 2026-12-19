import { useState } from 'react';
import { getAiUsageSummaries } from '../../api/assistantApi.js';
import { getUsers } from '../../api/userApi.js';
import UserRow from '../../components/admin/UserRow.jsx';
import Alert from '../../components/ui/Alert.jsx';
import Card from '../../components/ui/Card.jsx';
import ErrorAlert from '../../components/ui/ErrorAlert.jsx';
import LoadingSpinner from '../../components/ui/LoadingSpinner.jsx';
import PageHeader from '../../components/ui/PageHeader.jsx';
import Pagination from '../../components/ui/Pagination.jsx';
import {
  headerCellClasses,
  tableClasses,
  tableHeadClasses,
} from '../../components/ui/tableStyles.js';
import { ROLES } from '../../constants.js';
import { useAuth } from '../../context/AuthContext.jsx';
import { useApiData } from '../../hooks/useApiData.js';

/**
 * Loads a page of users, then the AI assistant usage of the customers on it (one request for all of them).
 * The users list must keep working when the agent service is down, so a usage error is kept apart
 * instead of failing the whole page.
 */
async function loadUsersPage(page) {
  const userPage = await getUsers({ page });
  const customerIds = userPage.content
    .filter((user) => user.roles.includes(ROLES.CUSTOMER))
    .map((user) => user.id);

  let aiUsages = [];
  let aiUsageError = null;
  if (customerIds.length > 0) {
    try {
      aiUsages = await getAiUsageSummaries(customerIds);
    } catch (usageError) {
      aiUsageError = usageError;
    }
  }
  return { userPage, aiUsages, aiUsageError };
}

/** ADMIN: every account, with their roles, whether they can sign in and (customers) their AI assistant usage. */
export default function AdminUsersPage() {
  const { user: currentUser } = useAuth();
  const [page, setPage] = useState(0);
  const [successMessage, setSuccessMessage] = useState('');
  const { data, isLoading, error, reload } = useApiData(() => loadUsersPage(page), [page]);

  const userPage = data?.userPage;
  const users = userPage?.content || [];
  const aiUsages = data?.aiUsages || [];

  function handleUserChanged(message) {
    setSuccessMessage(message);
    reload();
  }

  return (
    <div className="space-y-6">
      <PageHeader
        title="Users"
        description="A disabled user cannot sign in. If they are signed in right now, they stay signed in until their session ends (at most 60 minutes). New roles also apply from their next sign-in."
      />

      {successMessage && <Alert type="success">{successMessage}</Alert>}
      <ErrorAlert error={error} />
      {data?.aiUsageError && (
        <Alert type="warning">
          The customers&apos; AI assistant usage could not be loaded right now. Everything else on
          this page works.
        </Alert>
      )}
      {isLoading && <LoadingSpinner message="Loading users..." />}

      {!isLoading && users.length > 0 && (
        <Card padded={false} className="overflow-x-auto">
          <table className={tableClasses}>
            <thead className={tableHeadClasses}>
              <tr>
                <th className={headerCellClasses}>User</th>
                <th className={headerCellClasses}>Roles</th>
                <th className={headerCellClasses}>Status</th>
                <th className={headerCellClasses}>AI assistant</th>
                <th className={headerCellClasses}>
                  <span className="sr-only">Actions</span>
                </th>
              </tr>
            </thead>
            <tbody>
              {users.map((user) => (
                <UserRow
                  key={user.id}
                  user={user}
                  isCurrentUser={user.id === currentUser.id}
                  aiUsage={aiUsages.find((usage) => usage.customerId === user.id)}
                  onChanged={handleUserChanged}
                />
              ))}
            </tbody>
          </table>
        </Card>
      )}

      <Pagination page={page} totalPages={userPage?.totalPages || 0} onPageChange={setPage} />
    </div>
  );
}
