package com.ecom.order.order;

import java.math.BigDecimal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/**
 * One product line of an order, with the product data copied at order time. The product of a line changes only
 * when the customer accepts a replacement for a delayed item ({@link Order#replaceLine}); the category and the
 * quantity never change.
 */
@Entity
@Table(name = "order_items")
public class OrderItem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id")
    private Order order;

    @Column(nullable = false, length = 40)
    private String sku;

    @Column(name = "product_name", nullable = false, length = 150)
    private String productName;

    @Column(name = "category_code", nullable = false, length = 50, updatable = false)
    private String categoryCode;

    /** The price per unit the customer is charged for this line. */
    @Column(name = "unit_price", nullable = false, precision = 12, scale = 2)
    private BigDecimal unitPrice;

    @Column(nullable = false, updatable = false)
    private int quantity;

    @Column(name = "line_total", nullable = false, precision = 12, scale = 2)
    private BigDecimal lineTotal;

    protected OrderItem() {
        // for JPA
    }

    OrderItem(Order order, String sku, String productName, String categoryCode, BigDecimal unitPrice, int quantity) {
        this.order = order;
        this.sku = sku;
        this.productName = productName;
        this.categoryCode = categoryCode;
        this.unitPrice = unitPrice;
        this.quantity = quantity;
        this.lineTotal = unitPrice.multiply(BigDecimal.valueOf(quantity));
    }

    /** Puts another product on this line (called by {@link Order#replaceLine} only). */
    void replaceProduct(String newSku, String newProductName, BigDecimal chargedUnitPrice) {
        this.sku = newSku;
        this.productName = newProductName;
        this.unitPrice = chargedUnitPrice;
        this.lineTotal = chargedUnitPrice.multiply(BigDecimal.valueOf(quantity));
    }

    public Long getId() {
        return id;
    }

    public String getSku() {
        return sku;
    }

    public String getProductName() {
        return productName;
    }

    public String getCategoryCode() {
        return categoryCode;
    }

    public BigDecimal getUnitPrice() {
        return unitPrice;
    }

    public int getQuantity() {
        return quantity;
    }

    public BigDecimal getLineTotal() {
        return lineTotal;
    }
}
