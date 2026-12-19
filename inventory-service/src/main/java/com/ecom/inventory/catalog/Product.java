package com.ecom.inventory.catalog;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import org.hibernate.annotations.BatchSize;

/** A sellable product, identified by its SKU. Products are deactivated, never deleted (orders refer to them). */
@Entity
@Table(name = "products")
public class Product {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 40, updatable = false)
    private String sku;

    @Column(nullable = false, length = 150)
    private String name;

    @Column(length = 2000)
    private String description;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "category_id")
    private Category category;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal price;

    @Column(nullable = false, length = 3)
    private String currency;

    @Column(nullable = false)
    private boolean active = true;

    @OneToMany(mappedBy = "product", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("key")
    @BatchSize(size = 50)
    private List<ProductSpecification> specifications = new ArrayList<>();

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private long version;

    protected Product() {
        // for JPA
    }

    public Product(String sku, String name, String description, Category category, BigDecimal price,
            String currency) {
        this.sku = sku;
        this.name = name;
        this.description = description;
        this.category = category;
        this.price = price;
        this.currency = currency;
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
        updatedAt = createdAt;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    public void update(String name, String description, Category category, BigDecimal price, String currency,
            boolean active) {
        this.name = name;
        this.description = description;
        this.category = category;
        this.price = price;
        this.currency = currency;
        this.active = active;
    }

    /**
     * Replaces all specifications (the request always sends the complete list).
     * Existing keys are updated in place rather than deleted and re-inserted: Hibernate runs inserts before
     * deletes when flushing, which would break the (product_id, spec_key) unique key.
     */
    public void replaceSpecifications(List<SpecValue> newSpecifications) {
        Map<String, SpecValue> wanted = new LinkedHashMap<>();
        newSpecifications.forEach(spec -> wanted.put(spec.key(), spec));

        specifications.removeIf(existing -> !wanted.containsKey(existing.getKey()));
        for (ProductSpecification existing : specifications) {
            SpecValue update = wanted.remove(existing.getKey());
            existing.update(update.value(), update.keySpec());
        }
        wanted.values().forEach(spec ->
                specifications.add(new ProductSpecification(this, spec.key(), spec.value(), spec.keySpec())));
    }

    public void deactivate() {
        this.active = false;
    }

    public Long getId() {
        return id;
    }

    public String getSku() {
        return sku;
    }

    public String getName() {
        return name;
    }

    public String getDescription() {
        return description;
    }

    public Category getCategory() {
        return category;
    }

    public BigDecimal getPrice() {
        return price;
    }

    public String getCurrency() {
        return currency;
    }

    public boolean isActive() {
        return active;
    }

    public List<ProductSpecification> getSpecifications() {
        return Collections.unmodifiableList(specifications);
    }

    /** Plain value used when creating or replacing specifications. */
    public record SpecValue(String key, String value, boolean keySpec) {
    }
}
