package com.ecom.order.policy;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryRegistry;

/**
 * Asks the Policy & Knowledge service which policy versions are ACTIVE. Called as THIS service (SERVICE role),
 * because it is a check made by the backend, not on behalf of the customer.
 *
 * <p>BRD FR-2.2: if the policy cannot be verified, a refund must not be approved automatically. This client
 * therefore never throws: any failure becomes a "not verified" result, and the refund goes to a supervisor.
 *
 * <p>The read is retried once on a transient error, behind the {@code policy-service} circuit breaker (BRD NFR-4):
 * while the breaker is open, refunds go to a supervisor at once instead of waiting for a timeout.
 */
@Component
public class PolicyClient {

    private static final Logger log = LoggerFactory.getLogger(PolicyClient.class);

    private static final String SERVICE = "policy-service";

    private final RestClient restClient;
    private final CircuitBreaker circuitBreaker;
    private final Retry retry;

    public PolicyClient(@Qualifier("policyRestClient") RestClient restClient, CircuitBreakerRegistry circuitBreakers,
            RetryRegistry retries) {
        this.restClient = restClient;
        this.circuitBreaker = circuitBreakers.circuitBreaker(SERVICE);
        this.retry = retries.retry(SERVICE);
    }

    public PolicyCheck verify(Collection<PolicyReference> required) {
        Map<String, String> activeVersions;
        try {
            activeVersions = Retry.decorateSupplier(retry,
                    CircuitBreaker.decorateSupplier(circuitBreaker, this::activeVersions)).get();
        } catch (RuntimeException e) {
            // Any failure (timeout, 5xx, no service token, unexpected body) means "cannot verify", never "verified".
            log.warn("Policy service unavailable, refunds cannot be approved automatically: {}", e.getMessage());
            return PolicyCheck.notVerified("The policy service could not be reached to confirm the current policy.",
                    null);
        }
        List<String> confirmed = new ArrayList<>();
        List<String> problems = new ArrayList<>();
        for (PolicyReference reference : required) {
            String active = activeVersions.get(reference.documentKey());
            if (active == null) {
                problems.add("Policy " + reference.documentKey() + " has no active version.");
            } else if (!active.equals(reference.version())) {
                problems.add("Policy " + reference.documentKey() + " is now version " + active
                        + ", but the refund rules were written for version " + reference.version() + ".");
            } else {
                confirmed.add(reference.toString());
            }
        }
        String confirmedVersions = String.join(", ", confirmed);
        return problems.isEmpty()
                ? PolicyCheck.verified(confirmedVersions)
                : PolicyCheck.notVerified(String.join(" ", problems), confirmedVersions);
    }

    /** documentKey -> version of every ACTIVE policy document. */
    private Map<String, String> activeVersions() {
        DocumentPage page = restClient.get()
                .uri("/api/v1/policies/documents?status=ACTIVE&size=100")
                .retrieve()
                .body(DocumentPage.class);
        if (page == null || page.content() == null) {
            throw new IllegalStateException("empty response from the policy service");
        }
        Map<String, String> versions = new HashMap<>();
        page.content().forEach(document -> versions.put(document.documentKey(), document.version()));
        return versions;
    }

    /** The parts of the Policy service's document list that we use (other fields are ignored). */
    record DocumentPage(List<DocumentSummary> content) {
    }

    record DocumentSummary(String documentKey, String version, String status) {
    }
}
