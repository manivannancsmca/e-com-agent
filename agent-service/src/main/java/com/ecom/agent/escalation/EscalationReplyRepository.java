package com.ecom.agent.escalation;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface EscalationReplyRepository extends JpaRepository<EscalationReply, Long> {

    /** A case's replies, oldest first. */
    List<EscalationReply> findByEscalationIdOrderByCreatedAtAscIdAsc(String escalationId);

    /** How many replies each of these cases has (cases without replies are missing from the result). */
    @Query("select r.escalationId as escalationId, count(r) as replies from EscalationReply r "
            + "where r.escalationId in :escalationIds group by r.escalationId")
    List<ReplyCount> countReplies(Collection<String> escalationIds);

    interface ReplyCount {
        String getEscalationId();

        long getReplies();
    }
}
