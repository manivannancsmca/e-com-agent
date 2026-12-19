package com.ecom.order.refund;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.ecom.common.security.CurrentUser;
import com.ecom.order.refund.RefundDtos.CreateRefundRequest;
import com.ecom.order.refund.RefundDtos.EligibilityResponse;
import com.ecom.order.refund.RefundDtos.OrderRefundsResponse;
import com.ecom.order.refund.RefundDtos.RefundResponse;
import com.ecom.order.refund.RefundService.RequestOutcome;

/**
 * Refunds of one order. The tools of the AI assistant call these endpoints with the CUSTOMER'S own token, so the
 * same ownership checks apply whether the customer uses the assistant or the API directly.
 */
@RestController
@RequestMapping("/api/v1/orders/{orderNumber}/refunds")
public class RefundController {

    /** Sent by the AI assistant so the audit trail can link a refund to the assistant's execution. */
    public static final String AGENT_EXECUTION_HEADER = "X-Agent-Execution-Id";

    private final RefundService refundService;

    public RefundController(RefundService refundService) {
        this.refundService = refundService;
    }

    /** Refund status of every line of the order (the owner, or staff). */
    @GetMapping
    public OrderRefundsResponse list(@AuthenticationPrincipal Jwt jwt, @PathVariable String orderNumber) {
        return refundService.refundsOfOrder(CurrentUser.from(jwt), orderNumber);
    }

    /** Could this line be refunded now, and would it need a supervisor? Changes nothing. */
    @GetMapping("/eligibility")
    public EligibilityResponse eligibility(@AuthenticationPrincipal Jwt jwt, @PathVariable String orderNumber,
            @RequestParam @NotBlank @Size(max = 40) String sku) {
        return refundService.checkEligibility(CurrentUser.from(jwt), orderNumber, sku);
    }

    /**
     * Requests a refund of one line. 201 when a refund was created; 200 when this line already had one (that
     * refund is returned, nothing new is created). 422 with the reason when the rules do not allow a refund.
     */
    @PostMapping
    @PreAuthorize("hasRole('CUSTOMER')")
    public ResponseEntity<RefundResponse> request(@AuthenticationPrincipal Jwt jwt, @PathVariable String orderNumber,
            @Valid @RequestBody CreateRefundRequest request,
            @RequestHeader(name = AGENT_EXECUTION_HEADER, required = false)
            @Pattern(regexp = "^[A-Za-z0-9-]{8,64}$") String agentExecutionId) {
        RefundChannel channel = agentExecutionId == null ? RefundChannel.API : RefundChannel.AGENT;
        RequestOutcome outcome = refundService.requestRefund(CurrentUser.from(jwt), orderNumber, request, channel,
                agentExecutionId);
        return ResponseEntity.status(outcome.created() ? HttpStatus.CREATED : HttpStatus.OK).body(outcome.refund());
    }
}
