package com.ecom.order.replacement;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OrderItemReplacementRepository extends JpaRepository<OrderItemReplacement, Long> {

    Optional<OrderItemReplacement> findByOrderItemId(Long orderItemId);

    /** The replacement of the line that held {@code oldSku} before the swap. */
    Optional<OrderItemReplacement> findByOrderIdAndOldSkuIgnoreCase(Long orderId, String oldSku);

    List<OrderItemReplacement> findByOrderIdOrderByIdAsc(Long orderId);

    boolean existsByOrderIdAndStatus(Long orderId, OrderItemReplacement.Status status);

    /** Replacements in this status since before the given time, oldest change first (PayoutRecoveryJob). */
    List<OrderItemReplacement> findByStatusAndUpdatedAtBeforeOrderByUpdatedAtAsc(OrderItemReplacement.Status status,
            Instant before, Limit limit);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from OrderItemReplacement r where r.id = :id")
    Optional<OrderItemReplacement> findByIdForUpdate(@Param("id") Long id);
}
