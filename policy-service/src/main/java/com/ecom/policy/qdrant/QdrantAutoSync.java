package com.ecom.policy.qdrant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

import com.ecom.policy.document.PolicyChanged;
import com.ecom.policy.qdrant.QdrantDtos.QdrantSyncResponse;

/**
 * Keeps Qdrant in step with PostgreSQL without anyone calling {@code sync}:
 * <ol>
 *   <li>a few seconds after a policy is uploaded, activated or retired;</li>
 *   <li>at every {@code policy.qdrant.sync-interval}: repairs what the first trigger missed, for example a change
 *       made while Qdrant was down, or a collection deleted in the dashboard.</li>
 * </ol>
 * Both run in the background, so an upload never waits for Qdrant or fails because of it. Switch it off with
 * {@code policy.qdrant.auto-sync=false}; the class is then not created.
 */
@Component
@ConditionalOnBooleanProperty("policy.qdrant.auto-sync")
public class QdrantAutoSync {

    private static final Logger log = LoggerFactory.getLogger(QdrantAutoSync.class);

    private final QdrantPolicyService service;

    /** True after a failed sync, so a Qdrant outage is logged once, not at every check. */
    private volatile boolean failing;

    public QdrantAutoSync(QdrantPolicyService service) {
        this.service = service;
    }

    /** {@code @TransactionalEventListener}: only after the change is saved. {@code @Async}: on another thread. */
    @Async
    @TransactionalEventListener
    public void policyChanged(PolicyChanged change) {
        syncQuietly("policy " + change.documentKey() + " version " + change.version() + " became " + change.status());
    }

    /** The first check comes soon after a start, then one after every interval. */
    @Scheduled(initialDelayString = "10s", fixedDelayString = "${policy.qdrant.sync-interval}")
    public void checkRegularly() {
        syncQuietly("the regular check");
    }

    /** Never throws: Qdrant being down must not disturb the rest of the service. */
    private void syncQuietly(String reason) {
        try {
            QdrantSyncResponse result = service.sync();
            if (result.added() > 0 || result.removed() > 0 || failing) {
                log.info("Qdrant updated after {}: {} points added, {} removed, {} in total", reason,
                        result.added(), result.removed(), result.totalPoints());
            }
            failing = false;
        } catch (RuntimeException e) {
            if (!failing) {
                log.warn("Could not update Qdrant after {}: {} The regular check will try again.", reason,
                        e.getMessage());
            }
            failing = true;
        }
    }
}
