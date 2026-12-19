package com.ecom.agent.replacement;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Expires replacement proposals the customer did not answer in time (business decision, M4: 24 hours). Their held
 * stock is given back and the order keeps the delayed item. Switched off in tests, which call
 * {@link ProposalLifecycle#expireDue()} directly.
 */
@Component
@ConditionalOnProperty(name = "agent.replacement.expiry-job-enabled", havingValue = "true", matchIfMissing = true)
public class ProposalExpiryJob {

    private final ProposalLifecycle lifecycle;

    public ProposalExpiryJob(ProposalLifecycle lifecycle) {
        this.lifecycle = lifecycle;
    }

    @Scheduled(fixedDelayString = "${agent.replacement.expiry-check-interval}")
    public void expireDueProposals() {
        lifecycle.expireDue();
    }
}
