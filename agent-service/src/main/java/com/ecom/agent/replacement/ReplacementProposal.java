package com.ecom.agent.replacement;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/**
 * Alternatives offered to a customer for a delayed order line (BRD FR-3.3). A proposal never changes the order: the
 * customer must choose an option and confirm it, and the Order service then checks and swaps the item (FR-3.4).
 *
 * <p>Life: {@link ProposalStatus#PROPOSED} → ACCEPTED, EXPIRED or CLOSED. A proposal without options is created as
 * NO_ALTERNATIVES: it only tells the customer about the delay.
 */
@Entity
@Table(name = "replacement_proposals")
public class ReplacementProposal {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, updatable = false, length = 20)
    private String proposalId;

    @Column(nullable = false, updatable = false, length = 40)
    private String delayId;

    @Column(nullable = false, updatable = false, length = 30)
    private String orderNumber;

    @Column(nullable = false, updatable = false)
    private Long customerId;

    @Column(nullable = false, updatable = false, length = 40)
    private String originalSku;

    @Column(nullable = false, updatable = false, length = 200)
    private String originalProductName;

    @Column(nullable = false, updatable = false, length = 40)
    private String categoryCode;

    @Column(nullable = false, updatable = false)
    private int quantity;

    @Column(nullable = false, updatable = false, precision = 12, scale = 2)
    private BigDecimal paidUnitPrice;

    @Column(nullable = false, updatable = false, length = 3)
    private String currency;

    @Column(updatable = false, length = 300)
    private String delayReason;

    @Column(updatable = false)
    private LocalDate expectedRestockDate;

    @Column(nullable = false, updatable = false)
    private int expectedDelayDays;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ProposalStatus status;

    @Column(nullable = false, columnDefinition = "text")
    private String messageDraft;

    @Column(nullable = false, length = 10)
    private String draftSource;

    private Integer chosenOption;

    @Column(length = 40)
    private String closeReason;

    private Instant expiresAt;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    private Instant decidedAt;

    /** Optimistic locking: an expiry and an acceptance at the same moment cannot both win. */
    @Version
    private long version;

    /** At most two options, always needed together with the proposal, so they are loaded with it. */
    @OneToMany(mappedBy = "proposal", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    @OrderBy("optionNumber")
    private List<ReplacementOption> options = new ArrayList<>();

    protected ReplacementProposal() {
        // for JPA
    }

    /**
     * A new proposal, waiting for the customer until {@code expiresAt}. Add the options, then call
     * {@link #setMessage}. Without options, call {@link #markNoAlternatives()}.
     */
    public ReplacementProposal(String proposalId, String delayId, String orderNumber, long customerId,
            String originalSku, String originalProductName, String categoryCode, int quantity,
            BigDecimal paidUnitPrice, String currency, String delayReason, LocalDate expectedRestockDate,
            int expectedDelayDays, Instant expiresAt, Instant now) {
        this.proposalId = proposalId;
        this.delayId = delayId;
        this.orderNumber = orderNumber;
        this.customerId = customerId;
        this.originalSku = originalSku;
        this.originalProductName = originalProductName;
        this.categoryCode = categoryCode;
        this.quantity = quantity;
        this.paidUnitPrice = paidUnitPrice.setScale(2, RoundingMode.HALF_UP);
        this.currency = currency;
        this.delayReason = delayReason;
        this.expectedRestockDate = expectedRestockDate;
        this.expectedDelayDays = expectedDelayDays;
        this.status = ProposalStatus.PROPOSED;
        this.expiresAt = expiresAt;
        this.createdAt = now;
    }

    public void addOption(ReplacementOption option) {
        option.attachTo(this);
        options.add(option);
    }

    /** No alternative could be offered: the proposal only informs the customer about the delay. */
    public void markNoAlternatives() {
        status = ProposalStatus.NO_ALTERNATIVES;
        expiresAt = null;
    }

    /** @param source {@code MODEL} or {@code TEMPLATE} */
    public void setMessage(String text, String source) {
        this.messageDraft = text;
        this.draftSource = source;
    }

    /** Still waiting for the customer, and not expired. */
    public boolean isOpen(Instant now) {
        return status == ProposalStatus.PROPOSED && expiresAt != null && expiresAt.isAfter(now);
    }

    public Optional<ReplacementOption> option(int optionNumber) {
        return options.stream().filter(option -> option.getOptionNumber() == optionNumber).findFirst();
    }

    public Optional<ReplacementOption> optionForSku(String sku) {
        return options.stream().filter(option -> option.getSku().equals(sku)).findFirst();
    }

    /**
     * The Order service swapped the item for the option with this SKU. Recorded whatever the current status: the
     * order is the truth, even if this proposal expired a moment before the swap was confirmed.
     */
    public void accept(String newSku, Instant now) {
        status = ProposalStatus.ACCEPTED;
        decidedAt = now;
        closeReason = null;
        optionForSku(newSku).ifPresent(option -> {
            chosenOption = option.getOptionNumber();
            option.markTaken();
        });
    }

    /** @param newStatus EXPIRED or CLOSED */
    public void close(ProposalStatus newStatus, String reason, Instant now) {
        status = newStatus;
        closeReason = reason;
        decidedAt = now;
    }

    /** The references of the options whose stock is still held (to give back after the proposal ends). */
    public List<String> heldReservations() {
        return options.stream().filter(ReplacementOption::isHeld).map(ReplacementOption::getReservationRef).toList();
    }

    public void markReleased(String reservationRef) {
        options.stream()
                .filter(option -> option.getReservationRef().equals(reservationRef) && option.isHeld())
                .forEach(ReplacementOption::markReleased);
    }

    public Long getId() {
        return id;
    }

    public String getProposalId() {
        return proposalId;
    }

    public String getDelayId() {
        return delayId;
    }

    public String getOrderNumber() {
        return orderNumber;
    }

    public Long getCustomerId() {
        return customerId;
    }

    public String getOriginalSku() {
        return originalSku;
    }

    public String getOriginalProductName() {
        return originalProductName;
    }

    public String getCategoryCode() {
        return categoryCode;
    }

    public int getQuantity() {
        return quantity;
    }

    public BigDecimal getPaidUnitPrice() {
        return paidUnitPrice;
    }

    public String getCurrency() {
        return currency;
    }

    public String getDelayReason() {
        return delayReason;
    }

    public LocalDate getExpectedRestockDate() {
        return expectedRestockDate;
    }

    public int getExpectedDelayDays() {
        return expectedDelayDays;
    }

    public ProposalStatus getStatus() {
        return status;
    }

    public String getMessageDraft() {
        return messageDraft;
    }

    public String getDraftSource() {
        return draftSource;
    }

    public Integer getChosenOption() {
        return chosenOption;
    }

    public String getCloseReason() {
        return closeReason;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getDecidedAt() {
        return decidedAt;
    }

    public List<ReplacementOption> getOptions() {
        return List.copyOf(options);
    }
}
