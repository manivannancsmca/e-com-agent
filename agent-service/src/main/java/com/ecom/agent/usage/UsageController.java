package com.ecom.agent.usage;

import java.util.List;

import jakarta.validation.Valid;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.ecom.agent.usage.UsageDtos.BudgetUpdate;
import com.ecom.agent.usage.UsageDtos.BudgetView;
import com.ecom.agent.usage.UsageDtos.UsageSummary;
import com.ecom.common.exception.InvalidRequestException;
import com.ecom.common.security.CurrentUser;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * AI chat usage and budgets. A customer sees only their own usage (the id comes from the token); administrators
 * read and change any customer's limits.
 */
@RestController
@RequestMapping("/api/v1/agent/usage")
@Tag(name = "AI usage and budgets")
public class UsageController {

    /** The most customers one summaries request may ask for (a page of the admin users list is 20). */
    static final int MAX_SUMMARIES = 100;

    private final AiUsageService usage;

    public UsageController(AiUsageService usage) {
        this.usage = usage;
    }

    @GetMapping("/me")
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(summary = "Your AI assistant usage and limits",
            description = "Requests, tokens and cost used in the current minute, hour, day and month, with the "
                    + "limits that apply to you and what is left. Includes the allowance reserved for messages "
                    + "still being answered.")
    public UsageSummary myUsage(@AuthenticationPrincipal Jwt jwt) {
        return usage.summary(CurrentUser.from(jwt).userId());
    }

    @GetMapping("/budgets/{customerId}")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "A customer's AI chat budget (administrators)",
            description = "The customer's own settings (overrides is null when there are none and every default "
                    + "applies), the default limits, the limits in effect and the usage.")
    public BudgetView budget(@PathVariable long customerId) {
        return usage.budget(checked(customerId));
    }

    @GetMapping("/summaries")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Several customers' AI chat usage (administrators)",
            description = "The usage and limits of up to " + MAX_SUMMARIES + " customers in one request, e.g. "
                    + "?customerIds=101,102 for a page of the users list. Each customer appears once, in the order "
                    + "asked; a customer without settings of their own has the defaults.")
    public List<UsageSummary> summaries(@RequestParam List<Long> customerIds) {
        if (customerIds.isEmpty() || customerIds.size() > MAX_SUMMARIES) {
            throw new InvalidRequestException("INVALID_CUSTOMER_IDS",
                    "Give between 1 and " + MAX_SUMMARIES + " customer ids.");
        }
        customerIds.forEach(UsageController::checked);
        return usage.summaries(customerIds);
    }

    @PutMapping("/budgets/{customerId}")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Set a customer's AI chat budget (administrators)",
            description = "Replaces the customer's settings. A limit left out or null uses the default from the "
                    + "configuration. status SUSPENDED turns the AI chat off for the customer; budgetEnabled false "
                    + "removes the request, token and cost budget (the rate limits stay). Takes effect with the "
                    + "customer's next message.")
    public BudgetView updateBudget(@AuthenticationPrincipal Jwt jwt, @PathVariable long customerId,
            @Valid @RequestBody BudgetUpdate update) {
        return usage.updateBudget(checked(customerId), update, CurrentUser.from(jwt).userId());
    }

    // Checked here rather than with @Positive: a constraint on a parameter would change how the body's validation
    // errors are reported (without the usual VALIDATION_FAILED code).
    private static long checked(long customerId) {
        if (customerId <= 0) {
            throw new InvalidRequestException("INVALID_CUSTOMER_ID", "The customer id must be a positive number.");
        }
        return customerId;
    }
}
