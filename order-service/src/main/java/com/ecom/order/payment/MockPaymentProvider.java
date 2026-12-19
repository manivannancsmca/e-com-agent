package com.ecom.order.payment;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * DEVELOPMENT ONLY. A fake payment gateway: no money moves. Every reference it returns starts with "MOCK-",
 * so mock payments can never be mistaken for real ones in the database or in logs.
 *
 * <p>It is only active when {@code payment.provider=mock}. Charges above
 * {@code payment.mock.decline-amounts-above} and refunds above {@code payment.mock.decline-refunds-above} are
 * declined, so tests can exercise the failure paths.
 * Idempotency is kept in memory (enough for development; real gateways persist it), so after a restart the mock
 * no longer knows its earlier charges.
 */
@Component
@ConditionalOnProperty(name = "payment.provider", havingValue = "mock")
public class MockPaymentProvider implements PaymentProvider {

    private static final Logger log = LoggerFactory.getLogger(MockPaymentProvider.class);

    private final BigDecimal declineAbove;
    private final BigDecimal declineRefundsAbove;
    private final Map<String, ChargeResult> charges = new ConcurrentHashMap<>();
    private final Map<String, RefundResult> refunds = new ConcurrentHashMap<>();

    public MockPaymentProvider(@Value("${payment.mock.decline-amounts-above:999999999}") BigDecimal declineAbove,
            @Value("${payment.mock.decline-refunds-above:999999999}") BigDecimal declineRefundsAbove) {
        this.declineAbove = declineAbove;
        this.declineRefundsAbove = declineRefundsAbove;
        log.warn("MOCK payment provider is active: payments and refunds are simulated, no real money moves.");
    }

    @Override
    public String name() {
        return "MOCK";
    }

    @Override
    public ChargeResult charge(ChargeRequest request) {
        return charges.computeIfAbsent(request.idempotencyKey(), key -> {
            if (request.amount().compareTo(declineAbove) > 0) {
                log.info("MOCK charge declined for {} ({} {})", request.orderNumber(), request.amount(),
                        request.currency());
                return new ChargeResult(false, null, "Declined by mock provider: amount above test limit");
            }
            return new ChargeResult(true, "MOCK-PAY-" + shortId(), null);
        });
    }

    @Override
    public RefundResult refund(RefundRequest request) {
        return refunds.computeIfAbsent(request.idempotencyKey(), key -> {
            if (request.amount().compareTo(declineRefundsAbove) > 0) {
                log.info("MOCK refund declined for payment {} ({} {})", request.paymentReference(),
                        request.amount(), request.currency());
                return new RefundResult(false, null, "Declined by mock provider: refund above test limit");
            }
            return new RefundResult(true, "MOCK-REF-" + shortId(), null);
        });
    }

    @Override
    public Optional<ChargeResult> findCharge(String idempotencyKey) {
        return Optional.ofNullable(charges.get(idempotencyKey));
    }

    private static String shortId() {
        return UUID.randomUUID().toString().substring(0, 8).toUpperCase();
    }
}
