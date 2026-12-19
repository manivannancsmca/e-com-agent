package com.ecom.order.refund;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RefundApprovalRepository extends JpaRepository<RefundApproval, Long> {

    Optional<RefundApproval> findByApprovalId(String approvalId);

    Optional<RefundApproval> findByRefundId(Long refundId);

    List<RefundApproval> findByRefundIdIn(Collection<Long> refundIds);

    /** A null status means "any". */
    @Query("select a from RefundApproval a where (:status is null or a.status = :status)")
    Page<RefundApproval> search(@Param("status") RefundApproval.Status status, Pageable pageable);

    /** Row lock: two supervisors deciding at the same moment cannot both succeed. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from RefundApproval a where a.approvalId = :approvalId")
    Optional<RefundApproval> findByApprovalIdForUpdate(@Param("approvalId") String approvalId);
}
