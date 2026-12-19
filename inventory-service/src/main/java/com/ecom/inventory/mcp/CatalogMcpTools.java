package com.ecom.inventory.mcp;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;

import com.ecom.common.exception.InvalidRequestException;
import com.ecom.common.web.PageResponse;
import com.ecom.inventory.catalog.AlternativesService;
import com.ecom.inventory.catalog.CatalogDtos.ProductDetails;
import com.ecom.inventory.catalog.CatalogDtos.ProductSummary;
import com.ecom.inventory.catalog.CategoryService;
import com.ecom.inventory.catalog.ProductService;

import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * MCP tools: the ways an AI client can look up products. Every tool is read-only and calls the same services as
 * the public catalog REST API, so the answers and the error codes are the same.
 *
 * <p>Spring AI finds the {@code @McpTool} methods of this bean, describes them to MCP clients (name, description,
 * parameters as a JSON schema) and calls them. Each tool returns JSON text, or an error result with a stable code
 * such as {@code PRODUCT_NOT_FOUND} or {@code INVALID_ARGUMENT} (see {@link McpResults}).
 */
@Component
public class CatalogMcpTools {

    static final int DEFAULT_PAGE_SIZE = 10;
    static final int MAX_PAGE_SIZE = 50;
    /**
     * Highest page number. Deeper pages are refused: without a limit, a page such as 100000000 makes the database
     * offset overflow (an internal error) or asks the database to skip millions of rows.
     */
    static final int MAX_PAGE = 10_000;
    static final int MAX_COMPARED = 5;

    private final ProductService products;
    private final CategoryService categories;
    private final AlternativesService alternatives;
    private final McpResults results;

    public CatalogMcpTools(ProductService products, CategoryService categories, AlternativesService alternatives,
            McpResults results) {
        this.products = products;
        this.categories = categories;
        this.alternatives = alternatives;
        this.results = results;
    }

    @McpTool(name = "searchProducts", title = "Search products",
            description = "Finds products by a word from the product name, a category code and/or a price range. "
                    + "Returns SKU, name, category, price, currency and availability, sorted by name. Use short name "
                    + "words such as 'laptop' or 'headphones'. listCategories gives the category codes.",
            annotations = @McpTool.McpAnnotations(readOnlyHint = true, destructiveHint = false,
                    idempotentHint = true, openWorldHint = false))
    public CallToolResult searchProducts(
            @McpToolParam(required = false, description = "A word from the product name, e.g. laptop") String query,
            @McpToolParam(required = false, description = "Category code, e.g. electronics") String category,
            @McpToolParam(required = false, description = "Lowest price, e.g. 50") BigDecimal minPrice,
            @McpToolParam(required = false, description = "Highest price, e.g. 1000") BigDecimal maxPrice,
            @McpToolParam(required = false, description = "Page number, 0 to 10000 (default 0)") Integer page,
            @McpToolParam(required = false, description = "Products per page, 1 to 50 (default 10)") Integer size) {
        return results.run(() -> {
            PageRequest pageRequest = PageRequest.of(pageNumber(page), pageSize(size), Sort.by("name"));
            PageResponse<ProductSummary> found = products.search(category, text(query), price(minPrice, "minPrice"),
                    price(maxPrice, "maxPrice"), false, pageRequest);
            return new ProductSearchResult(found.content(), found.page(), found.totalPages(), found.totalElements());
        });
    }

    @McpTool(name = "getProductDetails", title = "Product details",
            description = "Gets one product by SKU: name, description, category, price, specifications and "
                    + "availability (in stock, units available, expected restock date).",
            annotations = @McpTool.McpAnnotations(readOnlyHint = true, destructiveHint = false,
                    idempotentHint = true, openWorldHint = false))
    public CallToolResult getProductDetails(
            @McpToolParam(description = "SKU, e.g. SKU-LAP-001") String sku) {
        return results.run(() -> products.getBySku(sku(sku)));
    }

    @McpTool(name = "compareProducts", title = "Compare products",
            description = "Gets the details of 2 to 5 products at once (price, specifications, availability), "
                    + "to compare them side by side.",
            annotations = @McpTool.McpAnnotations(readOnlyHint = true, destructiveHint = false,
                    idempotentHint = true, openWorldHint = false))
    public CallToolResult compareProducts(
            @McpToolParam(description = "2 to 5 SKUs, e.g. [\"SKU-LAP-001\", \"SKU-LAP-003\"]") List<String> skus) {
        return results.run(() -> {
            if (skus == null || skus.size() < 2 || skus.size() > MAX_COMPARED) {
                throw invalid("Give 2 to " + MAX_COMPARED + " SKUs to compare.");
            }
            return skus.stream().map(sku -> products.getBySku(sku(sku))).toList();
        });
    }

    @McpTool(name = "checkAvailability", title = "Check availability",
            description = "Says whether a product is in stock, how many units are available and, when it is out "
                    + "of stock, the expected restock date.",
            annotations = @McpTool.McpAnnotations(readOnlyHint = true, destructiveHint = false,
                    idempotentHint = true, openWorldHint = false))
    public CallToolResult checkAvailability(
            @McpToolParam(description = "SKU, e.g. SKU-HP-001") String sku) {
        return results.run(() -> {
            ProductDetails product = products.getBySku(sku(sku));
            return new ProductAvailability(product.sku(), product.name(), product.active(),
                    product.availability().inStock(), product.availability().availableQuantity(),
                    product.availability().expectedRestockDate());
        });
    }

    @McpTool(name = "findAlternativeProducts", title = "Find alternative products",
            description = "Finds in-stock products that could replace a product: same category, same key "
                    + "specifications, and a price close to the reference price. Closest price first.",
            annotations = @McpTool.McpAnnotations(readOnlyHint = true, destructiveHint = false,
                    idempotentHint = true, openWorldHint = false))
    public CallToolResult findAlternativeProducts(
            @McpToolParam(description = "SKU of the product to replace, e.g. SKU-HP-001") String sku,
            @McpToolParam(required = false, description = "Price to compare with, e.g. what was paid. Default: "
                    + "the product's current price") BigDecimal referencePrice,
            @McpToolParam(required = false, description = "Units needed, 1 to 100 (default 1)") Integer quantity) {
        return results.run(() -> {
            if (referencePrice != null && referencePrice.signum() <= 0) {
                throw invalid("referencePrice must be above 0.");
            }
            int units = quantity == null ? 1 : quantity;
            if (units < 1 || units > 100) {
                throw invalid("quantity must be between 1 and 100.");
            }
            return alternatives.find(sku(sku), referencePrice, units);
        });
    }

    @McpTool(name = "listCategories", title = "List categories",
            description = "Lists the product categories with their codes, names and descriptions.",
            annotations = @McpTool.McpAnnotations(readOnlyHint = true, destructiveHint = false,
                    idempotentHint = true, openWorldHint = false))
    public CallToolResult listCategories() {
        return results.run(categories::list);
    }

    // ---- answers ----

    /** One page of a product search. {@code page} starts at 0. */
    public record ProductSearchResult(List<ProductSummary> products, int page, int totalPages,
            long totalProducts) {
    }

    /** {@code active} is false for a product that is no longer sold. */
    public record ProductAvailability(String sku, String name, boolean active, boolean inStock,
            int availableQuantity, LocalDate expectedRestockDate) {
    }

    // ---- argument checks: an invalid argument is answered with INVALID_ARGUMENT, never with an exception ----

    static String sku(String value) {
        if (value == null || value.isBlank() || value.trim().length() > 40) {
            throw invalid("Give a SKU, e.g. SKU-LAP-001.");
        }
        return value.trim().toUpperCase();
    }

    private static String text(String value) {
        if (value != null && value.trim().length() > 100) {
            throw invalid("query must be at most 100 characters.");
        }
        return value;
    }

    private static BigDecimal price(BigDecimal value, String name) {
        if (value != null && value.signum() < 0) {
            throw invalid(name + " must not be negative.");
        }
        return value;
    }

    private static int pageNumber(Integer page) {
        if (page != null && (page < 0 || page > MAX_PAGE)) {
            throw invalid("page must be between 0 and " + MAX_PAGE + ".");
        }
        return page == null ? 0 : page;
    }

    private static int pageSize(Integer size) {
        if (size != null && (size < 1 || size > MAX_PAGE_SIZE)) {
            throw invalid("size must be between 1 and " + MAX_PAGE_SIZE + ".");
        }
        return size == null ? DEFAULT_PAGE_SIZE : size;
    }

    private static InvalidRequestException invalid(String message) {
        return new InvalidRequestException("INVALID_ARGUMENT", message);
    }
}
