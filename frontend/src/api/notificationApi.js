// Notification service: the signed-in user's inbox.
// Customers get their own notifications; supervisors and admins share the SUPERVISOR inbox.
import { httpClient } from './httpClient.js';

/**
 * Newest first: { inbox, unreadCount, notifications: [{ id, type, title, body, reference, orderNumber,
 * createdAt, readAt }] }. `readAt` is null while a notification is unread.
 */
export function getNotifications({ unreadOnly = false } = {}) {
  return httpClient.get('/notifications', { params: { unreadOnly } });
}

/** Marks one notification as read. Returns the notification. */
export function markNotificationRead(id) {
  return httpClient.post(`/notifications/${encodeURIComponent(id)}/read`);
}
