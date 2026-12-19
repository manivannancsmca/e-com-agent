// Helpers that turn backend values into text for the screen, so they look the same on every page.

const LOCALE = 'en-US';

/** formatMoney(29.99, 'USD') returns "$29.99". */
export function formatMoney(amount, currency) {
  if (amount === null || amount === undefined) {
    return '-';
  }
  return new Intl.NumberFormat(LOCALE, { style: 'currency', currency }).format(amount);
}

/** formatNumber(1500000) returns "1,500,000". */
export function formatNumber(number) {
  if (number === null || number === undefined) {
    return '-';
  }
  return new Intl.NumberFormat(LOCALE).format(number);
}

/**
 * A number with its word, singular or plural: formatCount(1, 'message') returns "1 message",
 * formatCount(1500, 'message') returns "1,500 messages". Give the plural when it is not just "+s".
 */
export function formatCount(count, singular, plural = `${singular}s`) {
  return `${formatNumber(count)} ${count === 1 ? singular : plural}`;
}

/** How long something took, from milliseconds: formatDuration(52811) returns "52.8 s", 72000 "1 min 12 s". */
export function formatDuration(milliseconds) {
  if (milliseconds === null || milliseconds === undefined) {
    return '-';
  }
  const seconds = Math.round(milliseconds / 100) / 10; // one digit after the point
  if (seconds < 60) {
    return `${seconds.toFixed(1)} s`;
  }
  const wholeSeconds = Math.round(milliseconds / 1000);
  return `${Math.floor(wholeSeconds / 60)} min ${wholeSeconds % 60} s`;
}

/**
 * For points in time such as "2026-12-15T10:30:00Z" (orderDate, requestedAt...).
 * Shown in the user's own time zone, e.g. "Dec 15, 2026, 4:00 PM".
 */
export function formatDateTime(timestamp) {
  if (!timestamp) {
    return '-';
  }
  return new Date(timestamp).toLocaleString(LOCALE, { dateStyle: 'medium', timeStyle: 'short' });
}

/**
 * For calendar dates without a time, such as "2026-12-20" (expectedDeliveryDate...): "Dec 20, 2026".
 * JavaScript reads "2026-12-20" as midnight UTC, so we format it in UTC too. Otherwise users west of
 * UTC would see the day before.
 */
export function formatDate(date) {
  if (!date) {
    return '-';
  }
  return new Date(date).toLocaleDateString(LOCALE, { dateStyle: 'medium', timeZone: 'UTC' });
}

/** formatStatus('REFUND_PENDING_APPROVAL') returns "Refund pending approval". */
export function formatStatus(status) {
  if (!status) {
    return '-';
  }
  const words = status.toLowerCase().replaceAll('_', ' ');
  return words.charAt(0).toUpperCase() + words.slice(1);
}
