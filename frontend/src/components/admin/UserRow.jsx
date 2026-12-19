import { useState } from 'react';
import { setUserEnabled, updateUserRoles } from '../../api/userApi.js';
import { ASSIGNABLE_ROLES, ROLES } from '../../constants.js';
import { formatCount, formatNumber, formatStatus } from '../../utils/formatters.js';
import Avatar from '../ui/Avatar.jsx';
import Button from '../ui/Button.jsx';
import ButtonLink from '../ui/ButtonLink.jsx';
import Checkbox from '../ui/Checkbox.jsx';
import ErrorAlert from '../ui/ErrorAlert.jsx';
import StatusBadge from '../ui/StatusBadge.jsx';
import { cellClasses, rowClasses } from '../ui/tableStyles.js';

/**
 * The "AI assistant" column: today's messages and this month's tokens, and "Suspended" when the assistant is
 * turned off for the customer. `usage` is undefined for users who are not customers (or when it could not load).
 */
function AiUsageCell({ usage }) {
  if (!usage) {
    return <span className="text-slate-400">-</span>;
  }
  const today = usage.limits.find((limit) => limit.limitType === 'DAILY_REQUESTS');
  const month = usage.limits.find((limit) => limit.limitType === 'MONTHLY_TOKENS');
  return (
    <div className="space-y-1">
      {usage.status === 'SUSPENDED' && <StatusBadge status="SUSPENDED" />}
      <p className="text-slate-700">
        {today.enforced
          ? `${formatNumber(today.used)} of ${formatCount(today.limit, 'message')} today`
          : `${formatCount(today.used, 'message')} today`}
      </p>
      <p className="text-xs text-slate-500">{formatCount(month.used, 'token')} this month</p>
    </div>
  );
}

/**
 * One user in the users table, with "Edit roles" and "Disable"/"Enable".
 * Customers also get "AI budget": a link to their AI assistant limits. `aiUsage` is their usage (customers only).
 * `isCurrentUser` is true for the admin's own row: they cannot remove their own ADMIN role or
 * disable themselves (the backend refuses that too, so nobody locks everyone out by mistake).
 * `onChanged(message)` is called after a successful change.
 */
export default function UserRow({ user, isCurrentUser, aiUsage, onChanged }) {
  const [isEditingRoles, setIsEditingRoles] = useState(false);
  const [selectedRoles, setSelectedRoles] = useState([]);
  const [isSaving, setIsSaving] = useState(false);
  const [error, setError] = useState(null);

  function startEditingRoles() {
    setSelectedRoles(user.roles);
    setError(null);
    setIsEditingRoles(true);
  }

  function toggleRole(role) {
    setSelectedRoles((current) =>
      current.includes(role) ? current.filter((item) => item !== role) : [...current, role],
    );
  }

  async function handleSaveRoles() {
    if (selectedRoles.length === 0) {
      setError(new Error('Choose at least one role.'));
      return;
    }
    setIsSaving(true);
    setError(null);
    try {
      await updateUserRoles(user.id, selectedRoles);
      setIsEditingRoles(false);
      onChanged(`The roles of ${user.email} were saved.`);
    } catch (saveError) {
      setError(saveError);
    } finally {
      setIsSaving(false);
    }
  }

  async function handleToggleEnabled() {
    const willEnable = !user.enabled;
    if (
      !willEnable &&
      !window.confirm(`Disable ${user.email}? They will no longer be able to sign in.`)
    ) {
      return;
    }
    setIsSaving(true);
    setError(null);
    try {
      await setUserEnabled(user.id, willEnable);
      onChanged(`${user.email} was ${willEnable ? 'enabled' : 'disabled'}.`);
    } catch (toggleError) {
      setError(toggleError);
    } finally {
      setIsSaving(false);
    }
  }

  return (
    <>
      <tr className={rowClasses}>
        <td className={cellClasses}>
          <div className="flex items-center gap-3">
            <Avatar name={user.fullName} size="sm" />
            <div className="min-w-0">
              <p className="font-medium text-slate-900">
                {user.fullName}{' '}
                {isCurrentUser && <span className="font-normal text-slate-500">(you)</span>}
              </p>
              <p className="text-xs text-slate-500">
                {user.email} &middot; #{user.id}
              </p>
            </div>
          </div>
        </td>
        <td className={cellClasses}>
          {isEditingRoles ? (
            <div className="flex flex-col gap-1.5">
              {ASSIGNABLE_ROLES.map((role) => (
                <Checkbox
                  key={role}
                  id={`role-${user.id}-${role}`}
                  label={formatStatus(role)}
                  checked={selectedRoles.includes(role)}
                  onChange={() => toggleRole(role)}
                  disabled={isCurrentUser && role === ROLES.ADMIN}
                />
              ))}
            </div>
          ) : (
            <div className="flex flex-wrap gap-1.5">
              {user.roles.map((role) => (
                <span
                  key={role}
                  className="rounded-md bg-slate-100 px-2 py-0.5 text-xs font-medium text-slate-700"
                >
                  {formatStatus(role)}
                </span>
              ))}
            </div>
          )}
        </td>
        <td className={cellClasses}>
          <StatusBadge status={user.enabled ? 'ENABLED' : 'DISABLED'} />
        </td>
        <td className={cellClasses}>
          <AiUsageCell usage={aiUsage} />
        </td>
        <td className={cellClasses}>
          <div className="flex justify-end gap-2">
            {isEditingRoles ? (
              <>
                <Button size="sm" onClick={handleSaveRoles} disabled={isSaving}>
                  Save
                </Button>
                <Button
                  variant="secondary"
                  size="sm"
                  onClick={() => setIsEditingRoles(false)}
                  disabled={isSaving}
                >
                  Cancel
                </Button>
              </>
            ) : (
              <>
                {user.roles.includes(ROLES.CUSTOMER) && (
                  <ButtonLink
                    to={`/admin/users/${user.id}/ai-budget`}
                    variant="secondary"
                    size="sm"
                  >
                    AI budget
                  </ButtonLink>
                )}
                <Button
                  variant="secondary"
                  size="sm"
                  onClick={startEditingRoles}
                  disabled={isSaving}
                >
                  Edit roles
                </Button>
                {!isCurrentUser && (
                  <Button
                    variant={user.enabled ? 'danger' : 'success'}
                    size="sm"
                    onClick={handleToggleEnabled}
                    disabled={isSaving}
                  >
                    {user.enabled ? 'Disable' : 'Enable'}
                  </Button>
                )}
              </>
            )}
          </div>
        </td>
      </tr>

      {error && (
        <tr>
          <td colSpan={5} className="px-6 pb-4">
            <ErrorAlert error={error} />
          </td>
        </tr>
      )}
    </>
  );
}
