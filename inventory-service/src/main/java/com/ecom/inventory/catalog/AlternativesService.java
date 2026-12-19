package com.ecom.inventory.catalog;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ecom.common.exception.NotFoundException;
import com.ecom.inventory.catalog.CatalogDtos.AlternativeProduct;
import com.ecom.inventory.catalog.CatalogDtos.AlternativesResponse;
import com.ecom.inventory.config.InventoryProperties;
import com.ecom.inventory.stock.StockLevel;
import com.ecom.inventory.stock.StockLevelRepository;

/**
 * Finds products that can replace a delayed one (BRD FR-3.2). A product qualifies when it is:
 * <ul>
 *   <li>active, in the same category and sold in the same currency;</li>
 *   <li>equal on every KEY specification of the original (e.g. RAM, storage, screen size for laptops);</li>
 *   <li>in stock for the whole quantity;</li>
 *   <li>priced within {@code inventory.alternatives.price-tolerance} of the reference price (the price the customer
 *       paid, when the caller gives it; otherwise the original's current price).</li>
 * </ul>
 * The closest prices come first, and at most {@code inventory.alternatives.max-results} are returned. A product
 * without key specifications has no alternatives: there is nothing to compare it on.
 */
@Service
@Transactional(readOnly = true)
public class AlternativesService {

    private final ProductRepository products;
    private final StockLevelRepository stockLevels;
    private final InventoryProperties properties;

    public AlternativesService(ProductRepository products, StockLevelRepository stockLevels,
            InventoryProperties properties) {
        this.products = products;
        this.stockLevels = stockLevels;
        this.properties = properties;
    }

    public AlternativesResponse find(String sku, BigDecimal referencePrice, int quantity) {
        Product original = products.findBySku(sku)
                .orElseThrow(() -> new NotFoundException("PRODUCT_NOT_FOUND", "Product " + sku + " not found."));
        BigDecimal reference = referencePrice != null ? referencePrice : original.getPrice();
        BigDecimal tolerance = properties.alternatives().priceTolerance();
        BigDecimal maxDifference = reference.multiply(tolerance);
        Map<String, String> keySpecs = keySpecs(original);

        List<Product> candidates = keySpecs.isEmpty() ? List.of()
                : products.findActiveInCategory(original.getCategory().getId()).stream()
                        .filter(product -> !product.getId().equals(original.getId()))
                        .filter(product -> product.getCurrency().equals(original.getCurrency()))
                        .filter(product -> product.getPrice().subtract(reference).abs().compareTo(maxDifference) <= 0)
                        .filter(product -> matchesKeySpecs(keySpecs, product))
                        .toList();
        Map<Long, StockLevel> stock = stockLevels.findByProductIdIn(candidates.stream().map(Product::getId).toList())
                .stream().collect(Collectors.toMap(StockLevel::getProductId, Function.identity()));

        List<AlternativeProduct> alternatives = candidates.stream()
                .filter(product -> available(stock.get(product.getId())) >= quantity)
                .sorted(Comparator.comparing((Product product) -> product.getPrice().subtract(reference).abs())
                        .thenComparing(Product::getPrice)
                        .thenComparing(Product::getSku))
                .limit(properties.alternatives().maxResults())
                .map(product -> new AlternativeProduct(product.getSku(), product.getName(), product.getPrice(),
                        product.getCurrency(), product.getPrice().subtract(reference),
                        available(stock.get(product.getId())), keySpecs(product), differences(original, product)))
                .toList();
        return new AlternativesResponse(original.getSku(), original.getName(), original.getCategory().getCode(),
                reference, original.getCurrency(), tolerance, quantity, keySpecs, alternatives);
    }

    private static boolean matchesKeySpecs(Map<String, String> wanted, Product candidate) {
        Map<String, String> offered = new LinkedHashMap<>();
        candidate.getSpecifications().forEach(spec -> offered.put(spec.getKey(), normalise(spec.getValue())));
        return wanted.entrySet().stream()
                .allMatch(entry -> normalise(entry.getValue()).equals(offered.get(entry.getKey())));
    }

    /** Non-key specifications that differ, in words, e.g. "battery_hours: 25 (original: 30)". */
    private static List<String> differences(Product original, Product candidate) {
        Map<String, String> originalSpecs = new LinkedHashMap<>();
        original.getSpecifications().stream().filter(spec -> !spec.isKeySpec())
                .forEach(spec -> originalSpecs.put(spec.getKey(), spec.getValue()));
        List<String> differences = new ArrayList<>();
        for (ProductSpecification spec : candidate.getSpecifications()) {
            if (spec.isKeySpec()) {
                continue;
            }
            String was = originalSpecs.get(spec.getKey());
            if (!Objects.equals(was == null ? null : normalise(was), normalise(spec.getValue()))) {
                differences.add(spec.getKey() + ": " + spec.getValue()
                        + (was == null ? "" : " (original: " + was + ")"));
            }
        }
        return differences;
    }

    private static Map<String, String> keySpecs(Product product) {
        Map<String, String> keySpecs = new LinkedHashMap<>();
        product.getSpecifications().stream().filter(ProductSpecification::isKeySpec)
                .forEach(spec -> keySpecs.put(spec.getKey(), spec.getValue()));
        return keySpecs;
    }

    private static String normalise(String value) {
        return value.strip().toLowerCase(Locale.ROOT);
    }

    private static int available(StockLevel stock) {
        return stock == null ? 0 : Math.max(0, stock.available());
    }
}
