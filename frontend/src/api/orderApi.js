// Order service: placing and viewing orders.
import { httpClient } from './httpClient.js';

/**
 * Places an order for the signed-in customer. `items` is [{ sku, quantity }].
 * We never send prices: the server looks them up, so nobody can choose their own price.
 *
 * `idempotencyKey` is a random id for this checkout attempt. If the same request is sent again with the
 * same key (for example after a timeout), the server returns the first order instead of placing a second one.
 */
export function placeOrder(items, idempotencyKey) {
  return httpClient.post('/orders', { items }, { headers: { 'Idempotency-Key': idempotencyKey } });
}

/**
 * One page of orders, newest first. Customers get their own orders, staff get everyone's.
 * Returns { content: [{ orderNumber, customerId, status, currency, totalAmount, orderDate, itemCount }],
 *           page, size, totalElements, totalPages }.
 */
export function getOrders({ status, page = 0, size = 10 } = {}) {
  return httpClient.get('/orders', { params: { status, page, size } });
}

/** One order with its items and payments. */
export function getOrder(orderNumber) {
  return httpClient.get(`/orders/${encodeURIComponent(orderNumber)}`);
}

/** ADMIN only. Moves the order to the next fulfilment step: PROCESSING, SHIPPED or DELIVERED. */
export function updateOrderStatus(orderNumber, { status, expectedDeliveryDate }) {
  return httpClient.patch(`/orders/${encodeURIComponent(orderNumber)}/status`, {
    status,
    expectedDeliveryDate: expectedDeliveryDate || null,
  });
}
