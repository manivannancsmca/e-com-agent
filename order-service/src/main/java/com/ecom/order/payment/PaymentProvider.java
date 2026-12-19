package com.ecom.order.payment;

import java.math.BigDecimal;
import java.util.Optional;

/**
 * The only way this service moves money. Implementations talk to a payment gateway (Stripe, Adyen, ...).
 * Development uses {@link MockPaymentProvider}, which is clearly labelled and moves no real money.
 *
 * <p>Contract for implementations:
 * <ul>
 *   <li>Both operations are <b>idempotent</b> per {@code idempotencyKey}: calling again with the same key returns
 *       the first result and never charges or refunds twice. Real gateways support this natively.</li>
 *   <li>A result is only {@code successful} when the provider has confirmed the operation.</li>
 * </ul>
 */
public interface PaymentProvider {

    /** Short provider name stored with each payment, e.g. "MOCK". */
    String name();

    ChargeResult charge(ChargeRequest request);

    RefundResult refund(RefundRequest request);

    /**
     * What happened to an earlier charge with this idempotency key, <b>without charging</b>: empty when the provider
     * never received such a charge. The stale-order cleanup uses it for orders whose placement was interrupted, when
     * the database cannot tell whether the money was taken. A real gateway adapter looks the payment up by this key.
     */
    Optional<ChargeResult> findCharge(String idempotencyKey);

    record ChargeRequest(String idempotencyKey, String orderNumber, BigDecimal amount, String currency) {
    }

    record ChargeResult(boolean successful, String providerReference, String failureReason) {
    }

    /** @param paymentReference the provider reference of the original charge */
    record RefundRequest(String idempotencyKey, String paymentReference, BigDecimal amount, String currency) {
    }

    record RefundResult(boolean successful, String providerReference, String failureReason) {
    }
}
