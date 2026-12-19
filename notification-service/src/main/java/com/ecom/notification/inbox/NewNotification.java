package com.ecom.notification.inbox;

/**
 * What to tell whom, before it is saved. Exactly one recipient: one customer, or a staff inbox (a role).
 *
 * @param customerId  the customer who receives it, or null for a staff inbox
 * @param role        the staff inbox that receives it ({@code SUPERVISOR}), or null for a customer
 * @param type        what it is about, e.g. {@code REPLACEMENT_PROPOSED}
 * @param reference   the id it is about (PRP-..., APR-..., ESC-...) or null
 * @param orderNumber the order it is about, or null
 */
public record NewNotification(Long customerId, String role, String type, String title, String body,
        String reference, String orderNumber) {

    private static final int MAX_TITLE = 150;

    public NewNotification {
        if ((customerId == null) == (role == null)) {
            throw new IllegalArgumentException("A notification has exactly one recipient: a customer or a role");
        }
        if (title.length() > MAX_TITLE) {
            title = title.substring(0, MAX_TITLE - 3) + "...";
        }
    }

    public static NewNotification forCustomer(long customerId, String type, String title, String body,
            String reference, String orderNumber) {
        return new NewNotification(customerId, null, type, title, body, reference, orderNumber);
    }

    public static NewNotification forRole(String role, String type, String title, String body, String reference,
            String orderNumber) {
        return new NewNotification(null, role, type, title, body, reference, orderNumber);
    }
}
