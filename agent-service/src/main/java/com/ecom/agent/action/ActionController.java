package com.ecom.agent.action;

import jakarta.validation.constraints.Pattern;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.ecom.agent.chat.ChatDtos;
import com.ecom.agent.execution.CustomerContext;
import com.ecom.common.security.CurrentUser;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * The customer's explicit decision on something the assistant prepared: a refund request, a replacement option or
 * an order cancellation (the Confirm and Cancel buttons). Only the customer who owns the action can use it, and each
 * action can be used once.
 */
@RestController
@RequestMapping("/api/v1/agent/actions")
@PreAuthorize("hasRole('CUSTOMER')")
@Tag(name = "Agent actions")
public class ActionController {

    private final ActionService actions;

    public ActionController(ActionService actions) {
        this.actions = actions;
    }

    @PostMapping("/{actionId}/confirm")
    @Operation(summary = "Confirm a prepared action",
            description = "The Order service then decides and acts. A refund request is paid automatically, sent to "
                    + "a supervisor, or refused; a replacement swaps the item and refunds a lower price; a "
                    + "cancellation cancels the order and refunds the full amount.")
    public ActionResult confirm(@AuthenticationPrincipal Jwt jwt,
            @PathVariable @Pattern(regexp = ChatDtos.ACTION_ID_PATTERN) String actionId) {
        return actions.confirm(customer(jwt), actionId);
    }

    @PostMapping("/{actionId}/cancel")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Discard a prepared action")
    public void cancel(@AuthenticationPrincipal Jwt jwt,
            @PathVariable @Pattern(regexp = ChatDtos.ACTION_ID_PATTERN) String actionId) {
        actions.cancel(customer(jwt), actionId);
    }

    /** The session is taken from the stored action, not from this call. */
    private static CustomerContext customer(Jwt jwt) {
        return new CustomerContext(CurrentUser.from(jwt).userId(), jwt.getTokenValue(), null);
    }
}
