package com.ecom.order.refund;

import jakarta.validation.Valid;

import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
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
import com.ecom.order.refund.RefundDtos.ApprovalResponse;
import com.ecom.order.refund.RefundDtos.ApproveRequest;
import com.ecom.order.refund.RefundDtos.RefundResponse;
import com.ecom.order.refund.RefundDtos.RejectRequest;

/** Supervisor approval of refunds (getPendingApprovals, approveRefund, rejectRefund in the BRD). */
@RestController
@RequestMapping("/api/v1/refunds/approvals")
@PreAuthorize("hasAnyRole('SUPERVISOR', 'ADMIN')")
public class RefundApprovalController {

    private final RefundApprovalService approvalService;

    public RefundApprovalController(RefundApprovalService approvalService) {
        this.approvalService = approvalService;
    }

    /** {@code status} defaults to PENDING; oldest requests first. */
    @GetMapping
    public PageResponse<ApprovalResponse> list(
            @RequestParam(defaultValue = "PENDING") RefundApproval.Status status,
            @PageableDefault(size = 20, sort = "requestedAt", direction = Sort.Direction.ASC) Pageable pageable) {
        return approvalService.list(status, pageable);
    }

    @GetMapping("/{approvalId}")
    public ApprovalResponse get(@PathVariable String approvalId) {
        return approvalService.get(approvalId);
    }

    /** Approves and immediately pays out the refund. The response shows the refund after the payout attempt. */
    @PostMapping("/{approvalId}/approve")
    public RefundResponse approve(@AuthenticationPrincipal Jwt jwt, @PathVariable String approvalId,
            @Valid @RequestBody(required = false) ApproveRequest request) {
        return approvalService.approve(CurrentUser.from(jwt), approvalId, request == null ? null : request.comment());
    }

    /** Rejects the refund. The reason is required and is shown to the customer. Final for this order line. */
    @PostMapping("/{approvalId}/reject")
    public RefundResponse reject(@AuthenticationPrincipal Jwt jwt, @PathVariable String approvalId,
            @Valid @RequestBody RejectRequest request) {
        return approvalService.reject(CurrentUser.from(jwt), approvalId, request.reason());
    }
}
