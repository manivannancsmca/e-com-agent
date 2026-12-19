package com.ecom.agent.replacement;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.ecom.common.security.CurrentUser;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * The customer's replacement proposals, for the web page (read only). To accept an option the customer tells the
 * assistant in the chat and presses Confirm (BRD FR-3.4).
 */
@RestController
@RequestMapping("/api/v1/agent/replacement-proposals")
@PreAuthorize("hasRole('CUSTOMER')")
@Tag(name = "Replacement proposals")
public class ProposalController {

    private final ReplacementProposalRepository proposals;

    public ProposalController(ReplacementProposalRepository proposals) {
        this.proposals = proposals;
    }

    @GetMapping
    @Operation(summary = "Your 10 latest replacement proposals, newest first")
    public List<ProposalResponse> myProposals(@AuthenticationPrincipal Jwt jwt) {
        long customerId = CurrentUser.from(jwt).userId();
        return proposals.findTop10ByCustomerIdOrderByCreatedAtDesc(customerId).stream()
                .map(ProposalResponse::from)
                .toList();
    }

    /**
     * @param status       PROPOSED (waiting for your answer), ACCEPTED, EXPIRED, CLOSED or NO_ALTERNATIVES
     * @param message      the message sent to you
     * @param chosenOption the option you accepted, if any
     */
    public record ProposalResponse(String proposalId, String orderNumber, String originalSku,
            String originalProductName, int quantity, BigDecimal paidUnitPrice, String currency, String delayReason,
            LocalDate expectedRestockDate, int expectedDelayDays, ProposalStatus status, String message,
            List<OptionResponse> options, Integer chosenOption, Instant expiresAt, Instant createdAt) {

        static ProposalResponse from(ReplacementProposal proposal) {
            List<OptionResponse> options = proposal.getOptions().stream()
                    .map(option -> new OptionResponse(option.getOptionNumber(), option.getSku(),
                            option.getProductName(), option.getUnitPrice(), option.getPriceDifference(),
                            option.getAdjustment(), option.getKeySpecs(), option.getDifferences(),
                            option.getHoldStatus()))
                    .toList();
            return new ProposalResponse(proposal.getProposalId(), proposal.getOrderNumber(),
                    proposal.getOriginalSku(), proposal.getOriginalProductName(), proposal.getQuantity(),
                    proposal.getPaidUnitPrice(), proposal.getCurrency(), proposal.getDelayReason(),
                    proposal.getExpectedRestockDate(), proposal.getExpectedDelayDays(), proposal.getStatus(),
                    proposal.getMessageDraft(), options, proposal.getChosenOption(), proposal.getExpiresAt(),
                    proposal.getCreatedAt());
        }
    }

    public record OptionResponse(int optionNumber, String sku, String productName, BigDecimal unitPrice,
            BigDecimal priceDifference, Adjustment adjustment, Map<String, String> keySpecs, List<String> differences,
            HoldStatus holdStatus) {
    }
}
