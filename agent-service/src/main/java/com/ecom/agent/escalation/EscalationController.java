package com.ecom.agent.escalation;

import jakarta.validation.Valid;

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

import com.ecom.agent.escalation.EscalationDtos.EscalationDetails;
import com.ecom.agent.escalation.EscalationDtos.EscalationSummary;
import com.ecom.agent.escalation.EscalationDtos.ReplyRequest;
import com.ecom.common.exception.InvalidRequestException;
import com.ecom.common.security.CurrentUser;
import com.ecom.common.web.PageResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * Escalated chats, for supervisors and administrators (the Escalations page). The staff member comes from the token;
 * customers and services get 403.
 */
@RestController
@RequestMapping("/api/v1/agent/escalations")
@PreAuthorize("hasAnyRole('SUPERVISOR', 'ADMIN')")
@Tag(name = "Escalations")
public class EscalationController {

    /** The largest page the list returns. */
    static final int MAX_PAGE_SIZE = 50;

    private final StaffEscalationService cases;

    public EscalationController(StaffEscalationService cases) {
        this.cases = cases;
    }

    @GetMapping
    @Operation(summary = "Escalated chats (supervisors and administrators)",
            description = "status OPEN (default): oldest first, so the customer who has waited longest is on top. "
                    + "status CLOSED: most recently closed first.")
    public PageResponse<EscalationSummary> list(@RequestParam(defaultValue = "OPEN") String status,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "10") int size) {
        if (!Escalation.OPEN.equals(status) && !Escalation.CLOSED.equals(status)) {
            throw new InvalidRequestException("INVALID_STATUS", "status must be OPEN or CLOSED.");
        }
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new InvalidRequestException("INVALID_PAGE",
                    "page must be 0 or more, and size between 1 and " + MAX_PAGE_SIZE + ".");
        }
        return cases.list(status, page, size);
    }

    @GetMapping("/{escalationId}")
    @Operation(summary = "One escalated chat",
            description = "The case with a copy of the chat, the tools the assistant called and the replies sent.")
    public EscalationDetails get(@PathVariable String escalationId) {
        return cases.details(escalationId);
    }

    @PostMapping("/{escalationId}/replies")
    @Operation(summary = "Answer the customer",
            description = "The reply is sent to the customer as a notification. With close=true the case is closed "
                    + "too. A closed case answers 409 ESCALATION_CLOSED.")
    public EscalationDetails reply(@AuthenticationPrincipal Jwt jwt, @PathVariable String escalationId,
            @Valid @RequestBody ReplyRequest request) {
        return cases.reply(CurrentUser.from(jwt).userId(), escalationId, request.message(), request.closesCase());
    }

    @PostMapping("/{escalationId}/close")
    @Operation(summary = "Close the case without a reply",
            description = "For example a duplicate, or a case settled by phone. The customer is not notified.")
    public EscalationDetails close(@AuthenticationPrincipal Jwt jwt, @PathVariable String escalationId) {
        return cases.close(CurrentUser.from(jwt).userId(), escalationId);
    }
}
