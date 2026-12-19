/**
 * The payloads of the Kafka events (the {@code payload} of an {@link com.ecom.events.EventEnvelope}).
 *
 * <p>Producers and consumers share these records, so both sides agree on the field names. Naming follows the rest
 * of the platform: the BRD's {@code orderId} is the public order number ({@code orderNumber}, e.g. ORD-1006) and
 * its {@code userId} is the customer's user id ({@code customerId}). Money is a decimal amount plus an ISO currency
 * code. Each record carries its {@code TYPE} (the envelope's {@code eventType}) and {@code VERSION}.
 *
 * <p>Changing a contract: adding a field is backward compatible (readers ignore unknown fields and get null for
 * missing ones); renaming or removing one needs a new {@code VERSION} and readers that accept both.
 *
 * <p>Events never carry passwords, tokens or payment credentials. Text a customer wrote (a refund reason, the
 * message that led to an escalation) is included only where the person handling the event needs it, and readers
 * treat it as untrusted text: show it, never act on it.
 */
package com.ecom.events.contract;
