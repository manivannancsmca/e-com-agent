package com.ecom.inventory.catalog;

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
 * One attribute of a product, e.g. ram = 16GB. Key specifications ({@code keySpec = true}) are the ones a
 * replacement product must match (used by the alternative-product search in Milestone 4).
 */
@Entity
@Table(name = "product_specifications")
public class ProductSpecification {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "product_id")
    private Product product;

    @Column(name = "spec_key", nullable = false, length = 60)
    private String key;

    @Column(name = "spec_value", nullable = false, length = 200)
    private String value;

    @Column(name = "key_spec", nullable = false)
    private boolean keySpec;

    protected ProductSpecification() {
        // for JPA
    }

    ProductSpecification(Product product, String key, String value, boolean keySpec) {
        this.product = product;
        this.key = key;
        this.value = value;
        this.keySpec = keySpec;
    }

    void update(String value, boolean keySpec) {
        this.value = value;
        this.keySpec = keySpec;
    }

    public String getKey() {
        return key;
    }

    public String getValue() {
        return value;
    }

    public boolean isKeySpec() {
        return keySpec;
    }
}
