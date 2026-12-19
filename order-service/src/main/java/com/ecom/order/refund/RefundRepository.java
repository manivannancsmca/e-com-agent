package com.ecom.order.refund;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RefundRepository extends JpaRepository<Refund, Long> {

    Optional<Refund> findByOrderItemId(Long orderItemId);

    List<Refund> findByOrderIdOrderByIdAsc(Long orderId);

    List<Refund> findByIdIn(Collection<Long> ids);

    /** Refunds whose payout was interrupted, oldest change first (PayoutRecoveryJob). */
    List<Refund> findByStatusInAndUpdatedAtBeforeOrderByUpdatedAtAsc(Collection<RefundStatus> statuses,
            Instant before, Limit limit);

    /** Row lock: only one request at a time can move a refund to its next status. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Refund r where r.id = :id")
    Optional<Refund> findByIdForUpdate(@Param("id") Long id);
}
