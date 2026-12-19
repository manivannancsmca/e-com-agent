package com.ecom.order.idempotency;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface IdempotencyRecordRepository extends JpaRepository<IdempotencyRecord, Long> {

    Optional<IdempotencyRecord> findByCustomerIdAndOperationAndIdempotencyKey(Long customerId, String operation,
            String idempotencyKey);
}
