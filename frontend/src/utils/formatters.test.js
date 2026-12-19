import { describe, expect, it } from 'vitest';
import {
  formatCount,
  formatDate,
  formatDuration,
  formatMoney,
  formatNumber,
  formatStatus,
} from './formatters.js';

describe('formatMoney', () => {
  it('formats an amount with its currency', () => {
    expect(formatMoney(29.99, 'USD')).toBe('$29.99');
    expect(formatMoney(1250, 'USD')).toBe('$1,250.00');
  });

  it('shows a dash when there is no amount', () => {
    expect(formatMoney(null, 'USD')).toBe('-');
  });
});

describe('formatNumber', () => {
  it('groups the thousands', () => {
    expect(formatNumber(1500000)).toBe('1,500,000');
    expect(formatNumber(6)).toBe('6');
  });

  it('shows a dash when there is no number', () => {
    expect(formatNumber(null)).toBe('-');
  });
});

describe('formatCount', () => {
  it('uses the singular for exactly one and the plural otherwise', () => {
    expect(formatCount(1, 'message')).toBe('1 message');
    expect(formatCount(0, 'message')).toBe('0 messages');
    expect(formatCount(1500, 'message')).toBe('1,500 messages');
  });

  it('takes a plural that is not just "+s"', () => {
    expect(formatCount(2, 'reply', 'replies')).toBe('2 replies');
  });
});

describe('formatDuration', () => {
  it('shows seconds with one digit after the point', () => {
    expect(formatDuration(52811)).toBe('52.8 s');
    expect(formatDuration(0)).toBe('0.0 s');
  });

  it('shows minutes and seconds from one minute on', () => {
    expect(formatDuration(59960)).toBe('1 min 0 s');
    expect(formatDuration(72000)).toBe('1 min 12 s');
  });

  it('shows a dash when the time is not known', () => {
    expect(formatDuration(undefined)).toBe('-');
  });
});

describe('formatDate', () => {
  it('shows a calendar date on the same day, whatever the time zone', () => {
    expect(formatDate('2026-12-20')).toBe('Dec 20, 2026');
  });

  it('shows a dash when there is no date', () => {
    expect(formatDate(null)).toBe('-');
  });
});

describe('formatStatus', () => {
  it('turns a status code into readable words', () => {
    expect(formatStatus('REFUND_PENDING_APPROVAL')).toBe('Refund pending approval');
    expect(formatStatus('DELIVERED')).toBe('Delivered');
  });
});
