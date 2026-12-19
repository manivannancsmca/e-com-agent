package com.ecom.inventory.catalog;

import java.math.BigDecimal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.ecom.common.web.PageResponse;
import com.ecom.inventory.catalog.CatalogDtos.AlternativesResponse;
import com.ecom.inventory.catalog.CatalogDtos.CreateProductRequest;
import com.ecom.inventory.catalog.CatalogDtos.ProductDetails;
import com.ecom.inventory.catalog.CatalogDtos.ProductSummary;
import com.ecom.inventory.catalog.CatalogDtos.UpdateProductRequest;

@RestController
@RequestMapping("/api/v1/inventory/products")
public class ProductController {

    private final ProductService productService;
    private final AlternativesService alternativesService;

    public ProductController(ProductService productService, AlternativesService alternativesService) {
        this.productService = productService;
        this.alternativesService = alternativesService;
    }

    /**
     * Product search, optionally by category code, name fragment and price range (inclusive). Public, and it lists
     * active products only, except for admins who ask for {@code includeInactive=true} (to find deactivated
     * products again).
     */
    @GetMapping
    @PreAuthorize("!#includeInactive or hasRole('ADMIN')")
    public PageResponse<ProductSummary> search(@RequestParam(required = false) String category,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) @DecimalMin("0.00") BigDecimal minPrice,
            @RequestParam(required = false) @DecimalMin("0.00") BigDecimal maxPrice,
            @RequestParam(defaultValue = "false") boolean includeInactive,
            @PageableDefault(size = 20, sort = "name") Pageable pageable) {
        return productService.search(category, q, minPrice, maxPrice, includeInactive, pageable);
    }

    @GetMapping("/{sku}")
    public ProductDetails get(@PathVariable String sku) {
        return productService.getBySku(sku);
    }

    /**
     * Products that could replace this one (same category, same key specifications, in stock, price within the
     * configured tolerance), closest price first. Public, like the rest of the catalog.
     *
     * @param price    the price to compare with, e.g. what the customer paid; defaults to the product's price
     * @param quantity units needed; alternatives must have at least this many available
     */
    @GetMapping("/{sku}/alternatives")
    public AlternativesResponse alternatives(@PathVariable String sku,
            @RequestParam(required = false) @DecimalMin("0.01") BigDecimal price,
            @RequestParam(defaultValue = "1") @Min(1) @Max(100) int quantity) {
        return alternativesService.find(sku, price, quantity);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('ADMIN')")
    public ProductDetails create(@Valid @RequestBody CreateProductRequest request) {
        return productService.create(request);
    }

    @PutMapping("/{sku}")
    @PreAuthorize("hasRole('ADMIN')")
    public ProductDetails update(@PathVariable String sku, @Valid @RequestBody UpdateProductRequest request) {
        return productService.update(sku, request);
    }

    /** Deactivates the product (it disappears from search; history keeps it). */
    @DeleteMapping("/{sku}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasRole('ADMIN')")
    public void delete(@PathVariable String sku) {
        productService.deactivate(sku);
    }
}
