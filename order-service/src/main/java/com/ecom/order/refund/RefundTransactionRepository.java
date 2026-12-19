package com.ecom.order.refund;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface RefundTransactionRepository extends JpaRepository<RefundTransaction, Long> {

    Optional<RefundTransaction> findByIdempotencyKey(String idempotencyKey);

    List<RefundTransaction> findByRefundIdIn(Collection<Long> refundIds);
}
