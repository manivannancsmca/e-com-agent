// Converts between the AI budget form and the agent service.
// Form fields always hold text (exactly what was typed); the backend wants numbers, or null for "use the default".

/**
 * The seven limits of an AI assistant budget, in the order the page shows them.
 * `field` is the name in the budget settings, `limitType` the name in the usage list (usage.limits).
 */
export const BUDGET_LIMITS = [
  { field: 'requestsPerMinute', limitType: 'REQUESTS_PER_MINUTE', label: 'Messages per minute' },
  { field: 'requestsPerHour', limitType: 'REQUESTS_PER_HOUR', label: 'Messages per hour' },
  { field: 'dailyRequestLimit', limitType: 'DAILY_REQUESTS', label: 'Messages per day' },
  { field: 'monthlyRequestLimit', limitType: 'MONTHLY_REQUESTS', label: 'Messages per month' },
  { field: 'dailyTokenLimit', limitType: 'DAILY_TOKENS', label: 'Tokens per day' },
  { field: 'monthlyTokenLimit', limitType: 'MONTHLY_TOKENS', label: 'Tokens per month' },
  { field: 'monthlyCostLimit', limitType: 'MONTHLY_COST', label: 'Cost per month', isMoney: true },
];

/** The label of a limit type, e.g. "Messages per day" for DAILY_REQUESTS. */
export function limitLabel(limitType) {
  const limit = BUDGET_LIMITS.find((item) => item.limitType === limitType);
  return limit ? limit.label : limitType;
}

/**
 * The form values for a customer's settings (budget.overrides).
 * A customer without settings of their own (null) gets: active, budget on, every limit empty (= default).
 */
export function budgetToFormValues(overrides) {
  const values = {
    status: overrides ? overrides.status : 'ACTIVE',
    budgetEnabled: overrides ? overrides.budgetEnabled : true,
  };
  BUDGET_LIMITS.forEach(({ field }) => {
    const limit = overrides ? overrides[field] : null;
    values[field] = limit === null || limit === undefined ? '' : String(limit);
  });
  return values;
}

/** The body for updateAiBudget. An empty limit becomes null, which means "use the default". */
export function toBudgetUpdateRequest(values) {
  const request = {
    status: values.status,
    budgetEnabled: values.budgetEnabled,
  };
  BUDGET_LIMITS.forEach(({ field }) => {
    const text = values[field].trim();
    request[field] = text === '' ? null : Number(text);
  });
  return request;
}
