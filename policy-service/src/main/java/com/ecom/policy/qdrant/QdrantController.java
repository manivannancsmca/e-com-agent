package com.ecom.policy.qdrant;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.ecom.policy.qdrant.QdrantDtos.QdrantSearchRequest;
import com.ecom.policy.qdrant.QdrantDtos.QdrantSearchResponse;
import com.ecom.policy.qdrant.QdrantDtos.QdrantStatusResponse;
import com.ecom.policy.qdrant.QdrantDtos.QdrantSyncResponse;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;

/**
 * Qdrant, to try out: see docs/12-qdrant.md. For administrators only, because the copy in Qdrant can be older than
 * the policies in PostgreSQL (seconds after a change, longer while Qdrant is down): a customer must never be shown
 * a policy that was replaced or withdrawn.
 */
@RestController
@RequestMapping("/api/v1/policies/qdrant")
@PreAuthorize("hasRole('ADMIN')")
public class QdrantController {

    private final QdrantPolicyService service;

    public QdrantController(QdrantPolicyService service) {
        this.service = service;
    }

    @Operation(summary = "1. Connect: is Qdrant reachable, and how many points does it hold?")
    @GetMapping
    public QdrantStatusResponse status() {
        return service.status();
    }

    @Operation(summary = "2. Store: copy what changed in the active policies from PostgreSQL to Qdrant now "
            + "(this also happens by itself after every policy change)")
    @PostMapping("/sync")
    public QdrantSyncResponse sync() {
        return service.sync();
    }

    @Operation(summary = "3. Search: the policy text closest in meaning to a question, found by Qdrant")
    @PostMapping("/search")
    public QdrantSearchResponse search(@Valid @RequestBody QdrantSearchRequest request) {
        return service.search(request);
    }
}
