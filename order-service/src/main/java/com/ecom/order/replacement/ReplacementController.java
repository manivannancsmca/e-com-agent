package com.ecom.order.replacement;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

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
import com.ecom.order.refund.RefundChannel;
import com.ecom.order.refund.RefundController;
import com.ecom.order.replacement.ReplacementDtos.ReplaceItemRequest;
import com.ecom.order.replacement.ReplacementDtos.ReplacementResponse;

/**
 * Replacing a delayed item with an alternative the agent proposed (BRD Workflow 2). The customer's own token is
 * required: the agent calls this only after the customer confirmed the option.
 */
@RestController
@RequestMapping("/api/v1/orders/{orderNumber}")
public class ReplacementController {

    private final ReplacementService replacementService;

    public ReplacementController(ReplacementService replacementService) {
        this.replacementService = replacementService;
    }

    /**
     * Swaps the item {@code sku} for the accepted option. 422 when a rule does not allow it (shipped order, price
     * difference too large, ...); 409 when the offer expired or the line was already replaced with something else.
     * Repeating the request continues the same replacement and never refunds twice.
     */
    @PostMapping("/items/{sku}/replacement")
    @PreAuthorize("hasRole('CUSTOMER')")
    public ReplacementResponse replace(@AuthenticationPrincipal Jwt jwt, @PathVariable String orderNumber,
            @PathVariable @NotBlank @Size(max = 40) String sku, @Valid @RequestBody ReplaceItemRequest request,
            @RequestHeader(name = RefundController.AGENT_EXECUTION_HEADER, required = false)
            @Pattern(regexp = "^[A-Za-z0-9-]{8,64}$") String agentExecutionId) {
        RefundChannel channel = agentExecutionId == null ? RefundChannel.API : RefundChannel.AGENT;
        return replacementService.replace(CurrentUser.from(jwt), orderNumber, sku, request, channel,
                agentExecutionId);
    }

    /** Replacements made in this order (the owner, or staff). */
    @GetMapping("/replacements")
    public List<ReplacementResponse> list(@AuthenticationPrincipal Jwt jwt, @PathVariable String orderNumber) {
        return replacementService.list(CurrentUser.from(jwt), orderNumber);
    }
}
