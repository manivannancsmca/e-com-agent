package com.ecom.inventory.catalog;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ecom.common.exception.ConflictException;
import com.ecom.common.exception.InvalidRequestException;
import com.ecom.common.exception.NotFoundException;
import com.ecom.common.web.PageResponse;
import com.ecom.inventory.catalog.CatalogDtos.Availability;
import com.ecom.inventory.catalog.CatalogDtos.CreateProductRequest;
import com.ecom.inventory.catalog.CatalogDtos.ProductDetails;
import com.ecom.inventory.catalog.CatalogDtos.ProductSummary;
import com.ecom.inventory.catalog.CatalogDtos.SpecificationDto;
import com.ecom.inventory.catalog.CatalogDtos.UpdateProductRequest;
import com.ecom.inventory.catalog.Product.SpecValue;
import com.ecom.inventory.stock.StockLevel;
import com.ecom.inventory.stock.StockLevelRepository;

@Service
@Transactional(readOnly = true)
public class ProductService {

    private final ProductRepository products;
    private final CategoryService categoryService;
    private final StockLevelRepository stockLevels;

    public ProductService(ProductRepository products, CategoryService categoryService,
            StockLevelRepository stockLevels) {
        this.products = products;
        this.categoryService = categoryService;
        this.stockLevels = stockLevels;
    }

    /**
     * Products by category, name fragment and price range (each optional; the price limits are inclusive).
     * The caller decides who may see inactive products (the controller allows it for admins only).
     */
    public PageResponse<ProductSummary> search(String categoryCode, String text, BigDecimal minPrice,
            BigDecimal maxPrice, boolean includeInactive, Pageable pageable) {
        if (minPrice != null && maxPrice != null && minPrice.compareTo(maxPrice) > 0) {
            throw new InvalidRequestException("INVALID_PRICE_RANGE", "minPrice must not be above maxPrice.");
        }
        Page<Product> page = products.search(blankToNull(categoryCode), blankToNull(text), minPrice, maxPrice,
                includeInactive, pageable);
        // One query for the stock of the whole page instead of one per product.
        Map<Long, StockLevel> stockByProduct = stockLevels
                .findByProductIdIn(page.getContent().stream().map(Product::getId).toList()).stream()
                .collect(Collectors.toMap(StockLevel::getProductId, Function.identity()));
        return PageResponse.from(page, product -> {
            int available = availableOf(stockByProduct.get(product.getId()));
            return new ProductSummary(product.getSku(), product.getName(), product.getCategory().getCode(),
                    product.getPrice(), product.getCurrency(), product.isActive(), available > 0, available);
        });
    }

    public ProductDetails getBySku(String sku) {
        return toDetails(find(sku));
    }

    /** Up to 20 SKUs of active products that start with {@code prefix}, in order (for completions). */
    public List<String> skusStartingWith(String prefix) {
        return products.findTop20BySkuStartingWithAndActiveTrueOrderBySkuAsc(prefix == null ? "" : prefix).stream()
                .map(Product::getSku)
                .toList();
    }

    @Transactional
    public ProductDetails create(CreateProductRequest request) {
        if (products.existsBySku(request.sku())) {
            throw new ConflictException("SKU_ALREADY_EXISTS", "A product with SKU " + request.sku() + " already exists.");
        }
        Category category = categoryService.find(request.categoryCode());
        Product product = new Product(request.sku(), request.name(), request.description(), category,
                request.price(), request.currency());
        product.replaceSpecifications(toSpecValues(request.specifications()));
        products.save(product);
        stockLevels.save(new StockLevel(product.getId(),
                request.initialStock() == null ? 0 : request.initialStock()));
        return toDetails(product);
    }

    @Transactional
    public ProductDetails update(String sku, UpdateProductRequest request) {
        Product product = find(sku);
        Category category = categoryService.find(request.categoryCode());
        product.update(request.name(), request.description(), category, request.price(), request.currency(),
                request.active());
        product.replaceSpecifications(toSpecValues(request.specifications()));
        return toDetails(product);
    }

    /** "Delete" deactivates: existing orders, refunds and reservations still refer to the product. */
    @Transactional
    public void deactivate(String sku) {
        find(sku).deactivate();
    }

    private Product find(String sku) {
        return products.findBySku(sku)
                .orElseThrow(() -> new NotFoundException("PRODUCT_NOT_FOUND", "Product " + sku + " not found."));
    }

    private ProductDetails toDetails(Product product) {
        StockLevel stock = stockLevels.findById(product.getId()).orElse(null);
        int available = availableOf(stock);
        List<SpecificationDto> specs = product.getSpecifications().stream()
                .map(spec -> new SpecificationDto(spec.getKey(), spec.getValue(), spec.isKeySpec()))
                .toList();
        return new ProductDetails(product.getSku(), product.getName(), product.getDescription(),
                product.getCategory().getCode(), product.getCategory().getName(), product.getPrice(),
                product.getCurrency(), product.isActive(), specs,
                new Availability(available > 0, available, stock == null ? null : stock.getExpectedRestockDate()));
    }

    private static int availableOf(StockLevel stock) {
        return stock == null ? 0 : Math.max(0, stock.available());
    }

    private static List<SpecValue> toSpecValues(List<SpecificationDto> specifications) {
        if (specifications == null) {
            return List.of();
        }
        return specifications.stream().map(spec -> new SpecValue(spec.key(), spec.value(), spec.keySpec())).toList();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
