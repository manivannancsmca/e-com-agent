package com.ecom.order.cancellation;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.ecom.common.security.CurrentUser;
import com.ecom.order.cancellation.CancellationDtos.CancelOrderRequest;
import com.ecom.order.cancellation.CancellationDtos.CancellationResponse;
import com.ecom.order.refund.RefundChannel;
import com.ecom.order.refund.RefundController;

/**
 * Cancelling an order (the customer who owns it). The AI assistant calls this with the customer's own token after
 * the customer confirmed, so the same ownership checks apply whichever way the customer asks.
 */
@RestController
@RequestMapping("/api/v1/orders/{orderNumber}")
public class CancellationController {

    private final CancellationService cancellationService;

    public CancellationController(CancellationService cancellationService) {
        this.cancellationService = cancellationService;
    }

    /**
     * Cancels the order and refunds what was paid. 422 when the order can no longer be cancelled (shipped,
     * delivered). Repeating the request returns the same cancellation and never refunds twice.
     */
    @PostMapping("/cancel")
    @PreAuthorize("hasRole('CUSTOMER')")
    public CancellationResponse cancel(@AuthenticationPrincipal Jwt jwt, @PathVariable String orderNumber,
            @Valid @RequestBody CancelOrderRequest request,
            @RequestHeader(name = RefundController.AGENT_EXECUTION_HEADER, required = false)
            @Pattern(regexp = "^[A-Za-z0-9-]{8,64}$") String agentExecutionId) {
        RefundChannel channel = agentExecutionId == null ? RefundChannel.API : RefundChannel.AGENT;
        return cancellationService.cancel(CurrentUser.from(jwt), orderNumber, request.reason(), channel,
                agentExecutionId);
    }

    /** The customer's cancellation of this order and its refund (the owner, or staff). */
    @GetMapping("/cancellation")
    public CancellationResponse get(@AuthenticationPrincipal Jwt jwt, @PathVariable String orderNumber) {
        return cancellationService.get(CurrentUser.from(jwt), orderNumber);
    }
}
