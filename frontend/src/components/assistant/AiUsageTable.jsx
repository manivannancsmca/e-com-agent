import { limitLabel } from '../../utils/budgetForm.js';
import { formatMoney, formatNumber } from '../../utils/formatters.js';

/**
 * AI assistant usage: one row per limit, with what is allowed, what is used and what is left.
 * `usage` comes from getMyAiUsage (a customer's own page) or is budget.usage from getAiBudget (the admin page).
 * The backend works out every number; this table only shows them.
 */
export default function AiUsageTable({ usage }) {
  // Cost is shown as money, every other limit as a plain number.
  function formatValue(limitType, value) {
    return limitType === 'MONTHLY_COST' ? formatMoney(value, usage.currency) : formatNumber(value);
  }

  return (
    <div className="overflow-x-auto">
      <table className="relative w-full text-left text-sm">
        <thead className="border-b border-slate-200 text-xs font-semibold tracking-wide text-slate-500 uppercase">
          <tr>
            <th className="py-2.5 pr-4">Limit</th>
            <th className="py-2.5 pr-4 text-right">Allowed</th>
            <th className="py-2.5 pr-4 pl-6">Used</th>
            <th className="py-2.5 pr-4 text-right">Left</th>
            <th className="py-2.5">
              <span className="sr-only">Checked</span>
            </th>
          </tr>
        </thead>
        <tbody>
          {usage.limits.map((limit) => (
            <tr key={limit.limitType} className="border-b border-slate-100 last:border-0">
              <td className="py-3 pr-4 font-medium text-slate-700">
                {limitLabel(limit.limitType)}
              </td>
              <td className="py-3 pr-4 text-right text-slate-600">
                {formatValue(limit.limitType, limit.limit)}
              </td>
              <td className="py-3 pr-4 pl-6">
                <div className="flex min-w-36 items-center gap-3">
                  <span className="w-20 shrink-0 text-slate-900">
                    {formatValue(limit.limitType, limit.used)}
                  </span>
                  {limit.enforced && <UsageBar used={limit.used} allowed={limit.limit} />}
                </div>
              </td>
              <td className="py-3 pr-4 text-right text-slate-600">
                {formatValue(limit.limitType, limit.remaining)}
              </td>
              <td className="py-3 text-xs text-slate-500">{!limit.enforced && 'Not checked'}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

/** A thin bar that fills up as the limit is used: blue, amber from 80 %, red when the limit is reached. */
function UsageBar({ used, allowed }) {
  const percent = allowed > 0 ? Math.min(100, Math.round((used / allowed) * 100)) : 0;
  let color = 'bg-brand-500';
  if (percent >= 100) {
    color = 'bg-red-500';
  } else if (percent >= 80) {
    color = 'bg-amber-500';
  }

  return (
    <div className="h-1.5 w-full rounded-full bg-slate-100" title={`${percent}% used`}>
      <div className={`h-1.5 rounded-full ${color}`} style={{ width: `${percent}%` }} />
    </div>
  );
}
