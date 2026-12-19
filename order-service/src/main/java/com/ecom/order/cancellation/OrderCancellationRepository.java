package com.ecom.order.cancellation;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ecom.order.payment.PayoutStatus;

public interface OrderCancellationRepository extends JpaRepository<OrderCancellation, Long> {

    Optional<OrderCancellation> findByOrderId(Long orderId);

    /** Cancellations whose refund has had no answer from the provider yet (PayoutRecoveryJob). */
    List<OrderCancellation> findByRefundStatusAndUpdatedAtBeforeOrderByUpdatedAtAsc(PayoutStatus refundStatus,
            Instant before, Limit limit);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from OrderCancellation c where c.id = :id")
    Optional<OrderCancellation> findByIdForUpdate(@Param("id") Long id);
}
