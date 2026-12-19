package com.ecom.inventory.catalog;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

/** Request and response bodies of the catalog endpoints. */
public final class CatalogDtos {

    private CatalogDtos() {
    }

    // ---- Categories ----

    public record CreateCategoryRequest(
            @NotBlank @Pattern(regexp = "^[a-z0-9-]{2,50}$", message = "lower-case letters, digits and '-' only")
            String code,
            @NotBlank @Size(max = 100) String name,
            @Size(max = 500) String description) {
    }

    public record UpdateCategoryRequest(@NotBlank @Size(max = 100) String name, @Size(max = 500) String description) {
    }

    public record CategoryResponse(String code, String name, String description) {

        static CategoryResponse from(Category category) {
            return new CategoryResponse(category.getCode(), category.getName(), category.getDescription());
        }
    }

    // ---- Products ----

    public record SpecificationDto(
            @NotBlank @Size(max = 60) String key,
            @NotBlank @Size(max = 200) String value,
            boolean keySpec) {
    }

    public record CreateProductRequest(
            @NotBlank @Pattern(regexp = "^[A-Z0-9-]{3,40}$", message = "upper-case letters, digits and '-' only")
            String sku,
            @NotBlank @Size(max = 150) String name,
            @Size(max = 2000) String description,
            @NotBlank String categoryCode,
            @NotNull @DecimalMin("0.01") @Digits(integer = 10, fraction = 2) BigDecimal price,
            @NotBlank @Pattern(regexp = "^[A-Z]{3}$", message = "ISO 4217 code, e.g. USD") String currency,
            List<@Valid SpecificationDto> specifications,
            @PositiveOrZero Integer initialStock) {
    }

    public record UpdateProductRequest(
            @NotBlank @Size(max = 150) String name,
            @Size(max = 2000) String description,
            @NotBlank String categoryCode,
            @NotNull @DecimalMin("0.01") @Digits(integer = 10, fraction = 2) BigDecimal price,
            @NotBlank @Pattern(regexp = "^[A-Z]{3}$", message = "ISO 4217 code, e.g. USD") String currency,
            List<@Valid SpecificationDto> specifications,
            @NotNull Boolean active) {
    }

    /** One row of a product list. {@code active} is only ever false in an admin's includeInactive search. */
    public record ProductSummary(String sku, String name, String categoryCode, BigDecimal price, String currency,
            boolean active, boolean inStock, int availableQuantity) {
    }

    /** Full product view, including specifications and availability. */
    public record ProductDetails(String sku, String name, String description, String categoryCode,
            String categoryName, BigDecimal price, String currency, boolean active,
            List<SpecificationDto> specifications, Availability availability) {
    }

    public record Availability(boolean inStock, int availableQuantity, LocalDate expectedRestockDate) {
    }

    // ---- Alternatives (BRD FR-3.2) ----

    /**
     * @param referencePrice the price alternatives are compared with (the price the customer paid, if given)
     * @param priceTolerance the allowed difference, as a fraction of the reference price
     * @param keySpecs       the original's key specifications, which every alternative matches
     */
    public record AlternativesResponse(String sku, String name, String categoryCode, BigDecimal referencePrice,
            String currency, BigDecimal priceTolerance, int quantity, Map<String, String> keySpecs,
            List<AlternativeProduct> alternatives) {
    }

    /**
     * @param priceDifference alternative price minus the reference price (negative: cheaper)
     * @param differences     non-key specifications that differ from the original
     */
    public record AlternativeProduct(String sku, String name, BigDecimal price, String currency,
            BigDecimal priceDifference, int availableQuantity, Map<String, String> keySpecs,
            List<String> differences) {
    }
}
