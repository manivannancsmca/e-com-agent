package com.ecom.agent.escalation;

import java.time.Instant;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import jakarta.persistence.LockModeType;

public interface EscalationRepository extends JpaRepository<Escalation, Long> {

    /**
     * The latest open case of this conversation opened after {@code since}, to reuse it. The row is locked
     * ({@code SELECT ... FOR UPDATE}), so a supervisor cannot close the case while the chat is adding to it.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Escalation> findFirstByCustomerIdAndSessionIdAndStatusAndCreatedAtAfterOrderByCreatedAtDesc(
            Long customerId, String sessionId, String status, Instant since);

    Optional<Escalation> findByEscalationId(String escalationId);

    /** The case, locked ({@code SELECT ... FOR UPDATE}) until the transaction ends: two replies or closes queue up. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from Escalation e where e.escalationId = :escalationId")
    Optional<Escalation> lockByEscalationId(String escalationId);

    Page<Escalation> findByStatus(String status, Pageable pageable);
}
