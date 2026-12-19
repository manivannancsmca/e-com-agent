package com.ecom.inventory.stock;

import java.time.Instant;
import java.util.List;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface StockReservationRepository extends JpaRepository<StockReservation, Long> {

    List<StockReservation> findByReservationRefOrderBySku(String reservationRef);

    /** Locks every row of one reservation, ordered by SKU (the same lock order used everywhere, to avoid deadlocks). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from StockReservation r where r.reservationRef = :ref order by r.sku")
    List<StockReservation> findByRefForUpdate(@Param("ref") String reservationRef);

    /** Stock of one order (see {@link StockReservation#getOrderRef()}), locked in SKU order. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from StockReservation r where r.orderRef = :orderRef order by r.sku")
    List<StockReservation> findByOrderRefForUpdate(@Param("orderRef") String orderRef);

    /** Taken stock of a SKU that has not shipped yet: the order lines a delay of this SKU affects. */
    @Query("""
            select r from StockReservation r
            where r.sku = :sku and r.orderRef is not null
              and r.status = com.ecom.inventory.stock.ReservationStatus.CONFIRMED
            order by r.orderRef
            """)
    List<StockReservation> findUnshippedOrderStock(@Param("sku") String sku);

    @Query("""
            select distinct r.reservationRef from StockReservation r
            where r.status = com.ecom.inventory.stock.ReservationStatus.ACTIVE and r.expiresAt < :now
            """)
    List<String> findExpiredActiveRefs(@Param("now") Instant now, Limit limit);
}
