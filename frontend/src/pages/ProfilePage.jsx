import { useState } from 'react';
import { getMyAiUsage } from '../api/assistantApi.js';
import { updateMyProfile } from '../api/userApi.js';
import MyAiUsage from '../components/assistant/MyAiUsage.jsx';
import Alert from '../components/ui/Alert.jsx';
import Avatar from '../components/ui/Avatar.jsx';
import Button from '../components/ui/Button.jsx';
import Card from '../components/ui/Card.jsx';
import ErrorAlert from '../components/ui/ErrorAlert.jsx';
import Input from '../components/ui/Input.jsx';
import LoadingSpinner from '../components/ui/LoadingSpinner.jsx';
import { ROLES } from '../constants.js';
import { useAuth } from '../context/AuthContext.jsx';
import { useApiData } from '../hooks/useApiData.js';
import { formatDateTime, formatStatus } from '../utils/formatters.js';

/**
 * The customer's AI assistant usage. It is a separate component so that only customers load it:
 * the backend answers this request for customers only.
 */
function MyAiUsageSection() {
  const { data: usage, isLoading, error } = useApiData(() => getMyAiUsage(), []);

  if (isLoading) {
    return <LoadingSpinner />;
  }
  return <MyAiUsage usage={usage} error={error} isFolded={false} />;
}

/** Everyone signed in: their account details and name. Customers also see their AI assistant usage. */
export default function ProfilePage() {
  const { user, updateUser, hasRole } = useAuth();
  const [fullName, setFullName] = useState(user.fullName);
  const [isSaving, setIsSaving] = useState(false);
  const [isSaved, setIsSaved] = useState(false);
  const [error, setError] = useState(null);
  const isCustomer = hasRole(ROLES.CUSTOMER);

  async function handleSubmit(event) {
    event.preventDefault();
    setIsSaving(true);
    setIsSaved(false);
    setError(null);
    try {
      const profile = await updateMyProfile(fullName.trim());
      updateUser(profile); // so the navigation bar shows the new name too
      setIsSaved(true);
    } catch (saveError) {
      setError(saveError);
    } finally {
      setIsSaving(false);
    }
  }

  return (
    <div className="space-y-6">
      {/* The header card: who is signed in */}
      <Card className="flex flex-wrap items-center gap-5">
        <Avatar name={user.fullName} size="lg" />
        <div className="min-w-0 flex-1">
          <h1 className="text-2xl font-bold tracking-tight text-slate-900">{user.fullName}</h1>
          <p className="text-slate-500">{user.email}</p>
          <div className="mt-2 flex flex-wrap gap-2">
            {user.roles.map((role) => (
              <span
                key={role}
                className="rounded-full bg-brand-50 px-2.5 py-0.5 text-xs font-medium text-brand-700 ring-1 ring-brand-600/20 ring-inset"
              >
                {formatStatus(role)}
              </span>
            ))}
          </div>
        </div>
        <p className="text-sm text-slate-500">Member since {formatDateTime(user.createdAt)}</p>
      </Card>

      {/* Customers on wide screens: the details and the AI usage next to each other.
          grid-cols-1 keeps the wide usage table inside its card on phones. */}
      <div className={`grid grid-cols-1 items-start gap-6 ${isCustomer ? 'xl:grid-cols-2' : ''}`}>
        <Card>
          <h2 className="text-lg font-semibold text-slate-900">Personal details</h2>
          <p className="mt-1 text-sm text-slate-500">This name is shown in the app.</p>

          <form onSubmit={handleSubmit} className="mt-6 space-y-4">
            <Input
              id="full-name"
              label="Full name"
              maxLength={120}
              value={fullName}
              onChange={(event) => setFullName(event.target.value)}
              required
              className="max-w-md"
            />
            {isSaved && <Alert type="success">Your profile was saved.</Alert>}
            <ErrorAlert error={error} />
            <Button type="submit" disabled={isSaving}>
              {isSaving ? 'Saving...' : 'Save changes'}
            </Button>
          </form>
        </Card>

        {isCustomer && <MyAiUsageSection />}
      </div>
    </div>
  );
}
