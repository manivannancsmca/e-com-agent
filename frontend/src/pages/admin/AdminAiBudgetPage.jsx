import { useState } from 'react';
import { useParams } from 'react-router';
import { getAiBudget, updateAiBudget } from '../../api/assistantApi.js';
import { getUser } from '../../api/userApi.js';
import AiBudgetForm from '../../components/admin/AiBudgetForm.jsx';
import AiUsageTable from '../../components/assistant/AiUsageTable.jsx';
import Alert from '../../components/ui/Alert.jsx';
import BackLink from '../../components/ui/BackLink.jsx';
import Card from '../../components/ui/Card.jsx';
import ErrorAlert from '../../components/ui/ErrorAlert.jsx';
import LoadingSpinner from '../../components/ui/LoadingSpinner.jsx';
import PageHeader from '../../components/ui/PageHeader.jsx';
import StatusBadge from '../../components/ui/StatusBadge.jsx';
import { ROLES } from '../../constants.js';
import { useApiData } from '../../hooks/useApiData.js';
import { budgetToFormValues, toBudgetUpdateRequest } from '../../utils/budgetForm.js';
import { formatDateTime } from '../../utils/formatters.js';

/** Loads everything the page shows at the same time. */
async function loadBudgetPage(userId) {
  const [user, budget] = await Promise.all([getUser(userId), getAiBudget(userId)]);
  return { user, budget };
}

/**
 * ADMIN: a customer's AI assistant usage, and their limits (or suspend the assistant for them).
 * The agent service checks every limit; this page only shows and changes the settings.
 */
export default function AdminAiBudgetPage() {
  const { userId } = useParams(); // from the URL: /admin/users/:userId/ai-budget
  const [isSaving, setIsSaving] = useState(false);
  const [saveError, setSaveError] = useState(null);
  const [successMessage, setSuccessMessage] = useState('');
  const { data, isLoading, error, reload } = useApiData(() => loadBudgetPage(userId), [userId]);

  async function handleSubmit(values) {
    const { user, budget } = data;
    const isSuspending = values.status === 'SUSPENDED' && budget.usage.status !== 'SUSPENDED';
    if (
      isSuspending &&
      !window.confirm(
        `Suspend the AI assistant for ${user.email}? They cannot chat with it until you set it back to Active.`,
      )
    ) {
      return;
    }
    setIsSaving(true);
    setSaveError(null);
    setSuccessMessage('');
    try {
      await updateAiBudget(userId, toBudgetUpdateRequest(values));
      setSuccessMessage(
        `The settings of ${user.email} were saved. They apply from their next message.`,
      );
      reload(); // show the limits now in effect
    } catch (updateError) {
      setSaveError(updateError);
    } finally {
      setIsSaving(false);
    }
  }

  if (isLoading) {
    return <LoadingSpinner />;
  }
  if (error) {
    return <ErrorAlert error={error} />;
  }

  const { user, budget } = data;
  const { usage, overrides } = budget;

  return (
    <div className="space-y-6">
      <BackLink to="/admin/users">Back to the users</BackLink>

      <PageHeader
        title="AI assistant budget"
        badge={<StatusBadge status={usage.status} />}
        description={`${user.fullName} · ${user.email}`}
      />
      <p className="-mt-2 max-w-3xl text-sm text-slate-600">
        Each message to the AI assistant counts towards these limits. When a limit is reached, the
        assistant tells the customer when they can try again. Daily limits restart at midnight and
        monthly limits on the 1st of the month ({usage.timeZone} time).
      </p>

      {!user.roles.includes(ROLES.CUSTOMER) && (
        <Alert type="warning">
          {user.fullName} is not a customer, so they cannot use the AI assistant. These settings
          only matter if they get the Customer role.
        </Alert>
      )}

      {successMessage && <Alert type="success">{successMessage}</Alert>}

      {/* Big screens: the usage and the settings next to each other.
          grid-cols-1 keeps the wide usage table inside its card on phones. */}
      <div className="grid grid-cols-1 items-start gap-6 2xl:grid-cols-2">
        <Card className="space-y-4">
          <h2 className="text-lg font-semibold text-slate-900">Usage</h2>
          {usage.requestsInProgress > 0 && (
            <p className="text-sm text-slate-600">
              Messages being answered right now: {usage.requestsInProgress}. Until they finish,
              &quot;Used&quot; includes the tokens held for them.
            </p>
          )}
          <AiUsageTable usage={usage} />
        </Card>

        <AiBudgetForm
          initialValues={budgetToFormValues(overrides)}
          defaults={budget.defaults}
          currency={usage.currency}
          isSaving={isSaving}
          error={saveError}
          onSubmit={handleSubmit}
        />
      </div>

      <p className="text-xs text-slate-500">
        {overrides
          ? `Last changed ${formatDateTime(overrides.updatedAt)} by user #${overrides.updatedBy}.`
          : 'This customer has no settings of their own yet: every default applies.'}
      </p>
    </div>
  );
}
