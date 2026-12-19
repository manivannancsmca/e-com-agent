package com.ecom.agent.replacement;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import com.ecom.agent.support.JsonColumns;

/**
 * One alternative offered in a {@link ReplacementProposal}. Its stock is held in the Inventory service under
 * {@link #getReservationRef()} until the customer answers or the proposal expires.
 */
@Entity
@Table(name = "replacement_options")
public class ReplacementOption {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "proposal_ref", nullable = false, updatable = false)
    private ReplacementProposal proposal;

    @Column(nullable = false, updatable = false)
    private int optionNumber;

    @Column(nullable = false, updatable = false, length = 40)
    private String sku;

    @Column(nullable = false, updatable = false, length = 200)
    private String productName;

    @Column(nullable = false, updatable = false, precision = 12, scale = 2)
    private BigDecimal unitPrice;

    @Column(nullable = false, updatable = false, precision = 12, scale = 2)
    private BigDecimal priceDifference;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 10)
    private Adjustment adjustment;

    @Convert(converter = JsonColumns.TextMap.class)
    @Column(nullable = false, updatable = false, columnDefinition = "json")
    private Map<String, String> keySpecs;

    @Convert(converter = JsonColumns.TextList.class)
    @Column(nullable = false, updatable = false, columnDefinition = "json")
    private List<String> differences;

    @Column(nullable = false, updatable = false, length = 64)
    private String reservationRef;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private HoldStatus holdStatus;

    private Instant holdExpiresAt;

    protected ReplacementOption() {
        // for JPA
    }

    /**
     * @param paidUnitPrice what the customer paid per unit for the delayed item: the price difference is measured
     *                      from it, not from the catalog price
     */
    public ReplacementOption(int optionNumber, String sku, String productName, BigDecimal unitPrice,
            BigDecimal paidUnitPrice, Map<String, String> keySpecs, List<String> differences, String reservationRef,
            Instant holdExpiresAt) {
        this.optionNumber = optionNumber;
        this.sku = sku;
        this.productName = productName;
        this.unitPrice = unitPrice.setScale(2, RoundingMode.HALF_UP);
        this.priceDifference = this.unitPrice.subtract(paidUnitPrice);
        this.adjustment = Adjustment.of(priceDifference);
        this.keySpecs = keySpecs == null ? Map.of() : Map.copyOf(keySpecs);
        this.differences = differences == null ? List.of() : List.copyOf(differences);
        this.reservationRef = reservationRef;
        this.holdStatus = HoldStatus.HELD;
        this.holdExpiresAt = holdExpiresAt;
    }

    void attachTo(ReplacementProposal proposal) {
        this.proposal = proposal;
    }

    /** The difference per unit, without sign (what is refunded, or what the shop pays). */
    public BigDecimal unitDifference() {
        return priceDifference.abs();
    }

    void markTaken() {
        holdStatus = HoldStatus.TAKEN;
    }

    void markReleased() {
        holdStatus = HoldStatus.RELEASED;
    }

    public boolean isHeld() {
        return holdStatus == HoldStatus.HELD;
    }

    public Long getId() {
        return id;
    }

    public int getOptionNumber() {
        return optionNumber;
    }

    public String getSku() {
        return sku;
    }

    public String getProductName() {
        return productName;
    }

    public BigDecimal getUnitPrice() {
        return unitPrice;
    }

    public BigDecimal getPriceDifference() {
        return priceDifference;
    }

    public Adjustment getAdjustment() {
        return adjustment;
    }

    public Map<String, String> getKeySpecs() {
        return keySpecs;
    }

    public List<String> getDifferences() {
        return differences;
    }

    public String getReservationRef() {
        return reservationRef;
    }

    public HoldStatus getHoldStatus() {
        return holdStatus;
    }

    public Instant getHoldExpiresAt() {
        return holdExpiresAt;
    }
}
