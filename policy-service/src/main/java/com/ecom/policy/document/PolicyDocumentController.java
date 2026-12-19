package com.ecom.policy.document;

import java.util.List;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.ecom.common.security.CurrentUser;
import com.ecom.common.web.PageResponse;
import com.ecom.policy.document.PolicyDocumentDtos.ChunkResponse;
import com.ecom.policy.document.PolicyDocumentDtos.PolicyDocumentResponse;
import com.ecom.policy.document.PolicyDocumentDtos.StatusChangeRequest;
import com.ecom.policy.document.PolicyDocumentDtos.StatusChangeResponse;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

/** Staff view of the policy library. Customers find policies through search instead. */
@RestController
@RequestMapping("/api/v1/policies/documents")
public class PolicyDocumentController {

    private final PolicyDocumentService service;

    public PolicyDocumentController(PolicyDocumentService service) {
        this.service = service;
    }

    @Operation(summary = "List policy document versions (every filter is optional)")
    /** Also open to other services: the Order service checks which policy versions are ACTIVE before refunds. */
    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPERVISOR', 'SERVICE')")
    public PageResponse<PolicyDocumentResponse> list(@RequestParam(required = false) PolicyStatus status,
            @RequestParam(required = false) String category, @RequestParam(required = false) String type,
            @RequestParam(required = false) String documentKey,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return service.list(status, category, type, documentKey, page, size);
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPERVISOR')")
    public PolicyDocumentResponse get(@PathVariable long id) {
        return service.get(id);
    }

    @Operation(summary = "The chunks a document was split into, as stored for search")
    @GetMapping("/{id}/chunks")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPERVISOR')")
    public List<ChunkResponse> chunks(@PathVariable long id) {
        return service.chunks(id);
    }

    @Operation(summary = "Audit trail of a document version's status changes")
    @GetMapping("/{id}/history")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPERVISOR')")
    public List<StatusChangeResponse> history(@PathVariable long id) {
        return service.history(id);
    }

    @Operation(summary = "Make this version the active one (publish a draft or roll back)")
    @PostMapping("/{id}/activate")
    @PreAuthorize("hasRole('ADMIN')")
    public PolicyDocumentResponse activate(@PathVariable long id,
            @Valid @RequestBody(required = false) StatusChangeRequest request, @AuthenticationPrincipal Jwt jwt) {
        return service.activate(id, request == null ? null : request.reason(), CurrentUser.from(jwt));
    }

    @Operation(summary = "Withdraw this version without a replacement")
    @PostMapping("/{id}/retire")
    @PreAuthorize("hasRole('ADMIN')")
    public PolicyDocumentResponse retire(@PathVariable long id,
            @Valid @RequestBody(required = false) StatusChangeRequest request, @AuthenticationPrincipal Jwt jwt) {
        return service.retire(id, request == null ? null : request.reason(), CurrentUser.from(jwt));
    }
}
