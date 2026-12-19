import { describe, expect, it } from 'vitest';
import { budgetToFormValues, limitLabel, toBudgetUpdateRequest } from './budgetForm.js';

describe('budgetToFormValues', () => {
  it('starts a customer without settings as active, with the budget on and every limit empty', () => {
    const values = budgetToFormValues(null);

    expect(values.status).toBe('ACTIVE');
    expect(values.budgetEnabled).toBe(true);
    expect(values.requestsPerMinute).toBe('');
    expect(values.monthlyCostLimit).toBe('');
  });

  it('shows the stored settings as text and leaves the defaults empty', () => {
    const values = budgetToFormValues({
      status: 'SUSPENDED',
      budgetEnabled: false,
      requestsPerMinute: 3,
      requestsPerHour: null,
      dailyTokenLimit: 50000,
      monthlyCostLimit: 7.5,
    });

    expect(values.status).toBe('SUSPENDED');
    expect(values.budgetEnabled).toBe(false);
    expect(values.requestsPerMinute).toBe('3');
    expect(values.requestsPerHour).toBe('');
    expect(values.dailyTokenLimit).toBe('50000');
    expect(values.monthlyCostLimit).toBe('7.5');
  });
});

describe('toBudgetUpdateRequest', () => {
  it('turns typed numbers into numbers and empty fields into null (use the default)', () => {
    const values = {
      ...budgetToFormValues(null),
      requestsPerMinute: ' 4 ',
      monthlyCostLimit: '12.50',
    };

    expect(toBudgetUpdateRequest(values)).toEqual({
      status: 'ACTIVE',
      budgetEnabled: true,
      requestsPerMinute: 4,
      requestsPerHour: null,
      dailyRequestLimit: null,
      monthlyRequestLimit: null,
      dailyTokenLimit: null,
      monthlyTokenLimit: null,
      monthlyCostLimit: 12.5,
    });
  });
});

describe('limitLabel', () => {
  it('names a limit type in plain words', () => {
    expect(limitLabel('DAILY_REQUESTS')).toBe('Messages per day');
    expect(limitLabel('SOMETHING_NEW')).toBe('SOMETHING_NEW');
  });
});
