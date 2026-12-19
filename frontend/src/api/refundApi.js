// Order service: refunds of order lines, and the supervisor's approval queue.
// The backend decides everything (eligibility, amount, whether a supervisor must approve).
import { httpClient } from './httpClient.js';

function refundsPath(orderNumber) {
  return `/orders/${encodeURIComponent(orderNumber)}/refunds`;
}

/** Refund status of every line of an order: { orderNumber, orderStatus, currency, lines: [...] }. */
export function getOrderRefunds(orderNumber) {
  return httpClient.get(refundsPath(orderNumber));
}

/**
 * Asks whether one line could be refunded now. Changes nothing.
 * `outcome` is ELIGIBLE_AUTOMATIC, ELIGIBLE_NEEDS_SUPERVISOR, NOT_ELIGIBLE or ALREADY_REQUESTED.
 */
export function checkRefundEligibility(orderNumber, sku) {
  return httpClient.get(`${refundsPath(orderNumber)}/eligibility`, { params: { sku } });
}

/** CUSTOMER only. Requests a refund of one line. There is no amount: it is always the line total. */
export function requestRefund(orderNumber, { sku, reason }) {
  return httpClient.post(refundsPath(orderNumber), { sku, reason });
}

/** SUPERVISOR or ADMIN. One page of approval requests with the given status, oldest first. */
export function getRefundApprovals({ status = 'PENDING', page = 0, size = 10 } = {}) {
  return httpClient.get('/refunds/approvals', { params: { status, page, size } });
}

/** Approves the refund and pays it out. The comment is optional. Returns the refund. */
export function approveRefund(approvalId, comment) {
  return httpClient.post(`/refunds/approvals/${encodeURIComponent(approvalId)}/approve`, {
    comment: comment || null,
  });
}

/** Rejects the refund. The reason is required and the customer will see it. Returns the refund. */
export function rejectRefund(approvalId, reason) {
  return httpClient.post(`/refunds/approvals/${encodeURIComponent(approvalId)}/reject`, {
    reason,
  });
}
