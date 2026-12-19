package com.ecom.agent.downstream;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * The parts of other services' JSON responses that the agent uses. Each service owns its API; these records only
 * read it. Unknown fields are ignored, so a service can add fields without breaking the agent. Status values are
 * kept as strings so a new status never breaks the agent either.
 */
public final class DownstreamDtos {

    private DownstreamDtos() {
    }

    // ---- Order & Payment service ----

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record OrderPage(List<OrderSummary> content, long totalElements) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record OrderSummary(String orderNumber, String status, String currency, BigDecimal totalAmount,
            Instant orderDate, int itemCount) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record OrderDetails(String orderNumber, String status, String currency, BigDecimal totalAmount,
            Instant orderDate, LocalDate expectedDeliveryDate, Instant shippedAt, Instant deliveredAt,
            String cancellationReason, List<OrderItem> items, List<Payment> payments) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record OrderItem(String sku, String productName, String categoryCode, BigDecimal unitPrice, int quantity,
            BigDecimal lineTotal) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Payment(String provider, BigDecimal amount, String currency, String status) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Eligibility(String orderNumber, String sku, String productName, String categoryCode,
            BigDecimal amount, String currency, String outcome, List<Reason> reasons, LocalDate deliveredOn,
            Long daysSinceDelivery, Integer returnWindowDays, LocalDate lastDayToRequest, String policyVersions,
            String existingRefundStatus) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Reason(String code, String message) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Refund(String orderNumber, String sku, String productName, String status, BigDecimal amount,
            String currency, String reason, List<String> reviewReasons, String approvalId, String decisionComment,
            String providerReference, String failureReason, Instant requestedAt, Instant completedAt) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record OrderRefunds(String orderNumber, String orderStatus, String currency, List<LineRefund> lines) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record LineRefund(String sku, String productName, BigDecimal lineTotal, String refundStatus,
            Refund refund) {
    }

    /** Body of {@code POST /api/v1/orders/{orderNumber}/refunds}. */
    public record RefundRequest(String sku, String reason) {
    }

    /**
     * An order as the background replacement workflow reads it (with the SERVICE token). It includes the owner, so
     * the workflow can check that the delay event names the right customer.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record OrderForWorkflow(String orderNumber, Long customerId, String status, String currency,
            List<OrderItem> items) {
    }

    /** Body of {@code POST /api/v1/orders/{orderNumber}/items/{sku}/replacement}. Prices are never sent. */
    public record ReplaceItemRequest(String proposalId, String newSku, String reservationRef) {
    }

    /** The Order service's answer to a replacement: what the customer now pays, and the price-difference refund. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Replacement(String orderNumber, String proposalId, String oldSku, String oldProductName,
            BigDecimal oldUnitPrice, String newSku, String newProductName, BigDecimal newUnitPrice,
            BigDecimal chargedUnitPrice, int quantity, String currency, String adjustment, BigDecimal refundAmount,
            String refundStatus, String providerReference, String status) {
    }

    /** Body of {@code POST /api/v1/orders/{orderNumber}/cancel}. */
    public record CancelOrderRequest(String reason) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Cancellation(String orderNumber, String orderStatus, String previousStatus, BigDecimal refundAmount,
            String currency, String refundStatus, String providerReference) {
    }

    // ---- Policy & Knowledge service ----

    /** Body of {@code POST /api/v1/policies/search}. */
    public record PolicySearchRequest(String query, String category, Integer topK) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PolicySearchResponse(boolean noRelevantPolicyFound, List<PolicyResult> results, String notice) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PolicyResult(int rank, String content, Double similarity, PolicySource source) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PolicySource(String documentKey, String version, String title, String category, String type,
            String section, Integer page) {
    }

    // ---- Inventory & Catalog service ----

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Product(String sku, String name, String description, String categoryCode, String categoryName,
            BigDecimal price, String currency, boolean active, Availability availability) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Availability(boolean inStock, int availableQuantity, LocalDate expectedRestockDate) {
    }

    /** Answer of the {@code searchProducts} tool of the product-catalog MCP server: one page, sorted by name. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ProductPage(List<ProductSummary> products, int page, int totalPages, long totalProducts) {
    }

    /** One category of the {@code listCategories} tool of the product-catalog MCP server. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Category(String code, String name, String description) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ProductSummary(String sku, String name, String categoryCode, BigDecimal price, String currency,
            boolean inStock, int availableQuantity) {
    }

    /** Answer of {@code GET /api/v1/inventory/products/{sku}/alternatives} (BRD FR-3.2). */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Alternatives(String sku, String name, String categoryCode, BigDecimal referencePrice,
            String currency, Map<String, String> keySpecs, List<Alternative> alternatives) {
    }

    /** @param priceDifference the alternative's price minus the reference price (negative: cheaper) */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Alternative(String sku, String name, BigDecimal price, String currency, BigDecimal priceDifference,
            int availableQuantity, Map<String, String> keySpecs, List<String> differences) {
    }

    /** Body of {@code POST /api/v1/inventory/reservations}. Repeating it with the same reference changes nothing. */
    public record ReserveRequest(String reservationRef, String referenceType, long customerId,
            List<ReserveItem> items, int ttlMinutes) {
    }

    public record ReserveItem(String sku, int quantity) {
    }

    /** @param status ACTIVE (held), CONFIRMED (taken by an order), RELEASED, EXPIRED, ... */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Reservation(String reservationRef, String referenceType, Long customerId, String status,
            Instant expiresAt) {
    }
}
