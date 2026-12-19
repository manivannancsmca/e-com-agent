package com.ecom.order.payment;

import org.springframework.http.HttpStatus;

import com.ecom.common.exception.ApiException;

/**
 * The payment provider did not answer a charge, so nobody knows whether the money was taken. The order is left
 * CREATED for the stale-order cleanup, which asks the provider later, refunds any charge and cancels the order.
 *
 * <p>Deliberately not a {@code DownstreamServiceException}: that one frees an {@code Idempotency-Key} for a retry,
 * and a retry here could charge the customer for a second order.
 */
public class PaymentOutcomeUnknownException extends ApiException {

    public PaymentOutcomeUnknownException(String orderNumber) {
        super(HttpStatus.SERVICE_UNAVAILABLE, "PAYMENT_OUTCOME_UNKNOWN", "We could not confirm the payment for order "
                + orderNumber + ", so the order will not go ahead. It is cancelled automatically within about 15 "
                + "minutes, and any amount taken is refunded. You can place the order again.");
    }
}
