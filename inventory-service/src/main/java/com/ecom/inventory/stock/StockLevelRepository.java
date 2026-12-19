package com.ecom.inventory.stock;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface StockLevelRepository extends JpaRepository<StockLevel, Long> {

    /** SELECT ... FOR UPDATE: other transactions wait until ours commits before they can change this stock row. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from StockLevel s where s.productId = :productId")
    Optional<StockLevel> findByIdForUpdate(@Param("productId") Long productId);

    List<StockLevel> findByProductIdIn(Collection<Long> productIds);
}
