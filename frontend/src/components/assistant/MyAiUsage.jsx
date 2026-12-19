import { formatCount, formatNumber } from '../../utils/formatters.js';
import Alert from '../ui/Alert.jsx';
import Card from '../ui/Card.jsx';
import ErrorAlert from '../ui/ErrorAlert.jsx';
import Icon from '../ui/Icon.jsx';
import AiUsageTable from './AiUsageTable.jsx';

/**
 * The customer's own AI assistant usage. `usage` comes from getMyAiUsage (null until it has loaded).
 * - Folded (the Assistant page): a one-line summary; a click opens the details.
 * - Not folded (the profile page): a card with a heading, which also says when the assistant is suspended.
 * The backend counts everything; this only shows its numbers.
 */
export default function MyAiUsage({ usage, error, isFolded = true }) {
  if (error) {
    return <ErrorAlert error={error} />;
  }
  if (!usage) {
    return null;
  }

  // The same details in both layouts.
  const details = (
    <>
      <p className="text-sm text-slate-600">
        Each message to the assistant counts towards these limits. Daily limits restart at midnight
        and monthly limits on the 1st of the month ({usage.timeZone} time).
      </p>
      {usage.requestsInProgress > 0 && (
        <p className="text-sm text-slate-600">
          A message is being answered right now. Until it is finished, &quot;Used&quot; includes the
          tokens held for it.
        </p>
      )}
      <AiUsageTable usage={usage} />
    </>
  );

  if (!isFolded) {
    return (
      <Card className="space-y-4">
        <h2 className="text-lg font-semibold text-slate-900">AI assistant usage</h2>
        {usage.status === 'SUSPENDED' && (
          <Alert type="warning">
            The AI assistant is not available for your account. Please contact customer support.
          </Alert>
        )}
        {details}
      </Card>
    );
  }

  const today = usage.limits.find((limit) => limit.limitType === 'DAILY_REQUESTS');
  const summary =
    today && today.enforced
      ? `Your usage today: ${formatNumber(today.used)} of ${formatCount(today.limit, 'message')}`
      : 'Your usage';

  // <details> is a plain HTML element that opens and closes by itself, so no state is needed.
  return (
    <details className="group rounded-2xl border border-slate-200 bg-white px-5 py-4 text-sm shadow-xs">
      <summary className="flex cursor-pointer list-none items-center justify-between gap-3 font-medium text-slate-700">
        {summary}
        <Icon
          name="chevronRight"
          className="size-4 text-slate-400 transition group-open:rotate-90"
        />
      </summary>
      <div className="mt-4 max-w-4xl space-y-3">{details}</div>
    </details>
  );
}
