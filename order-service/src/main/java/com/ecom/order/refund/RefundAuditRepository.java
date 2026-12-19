package com.ecom.order.refund;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface RefundAuditRepository extends JpaRepository<RefundAuditEvent, Long> {

    List<RefundAuditEvent> findByOrderNumberOrderByIdAsc(String orderNumber);
}
