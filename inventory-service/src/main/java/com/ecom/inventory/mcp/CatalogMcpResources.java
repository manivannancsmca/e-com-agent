package com.ecom.inventory.mcp;

import java.util.List;

import org.springframework.ai.mcp.annotation.McpComplete;
import org.springframework.ai.mcp.annotation.McpResource;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;

import com.ecom.common.web.PageResponse;
import com.ecom.inventory.catalog.CatalogDtos.CategoryResponse;
import com.ecom.inventory.catalog.CatalogDtos.ProductSummary;
import com.ecom.inventory.catalog.CategoryService;
import com.ecom.inventory.catalog.ProductService;
import com.ecom.inventory.mcp.CatalogMcpTools.ProductSearchResult;


/**
 * MCP resources: catalog data an AI client can read by address (URI) instead of calling a tool, for example to
 * attach a product to a conversation. All are JSON.
 *
 * <ul>
 *   <li>{@code catalog://categories}: every category.</li>
 *   <li>{@code catalog://products/{sku}}: one product with specifications and availability.</li>
 *   <li>{@code catalog://categories/{code}/products}: the products of one category (first 50, by name).</li>
 * </ul>
 * The two templates also offer completions: a client can ask for the SKUs or category codes that start with what
 * the user typed so far.
 *
 * <p>An unknown SKU or category is answered with an MCP error whose message is the catalog's own, e.g. "Product
 * SKU-X not found." (see {@link McpResults#read}).
 */
@Component
public class CatalogMcpResources {

    private static final int MAX_COMPLETIONS = 20;
    private static final int CATEGORY_PRODUCTS = 50;

    private final ProductService products;
    private final CategoryService categories;
    private final McpResults results;

    public CatalogMcpResources(ProductService products, CategoryService categories, McpResults results) {
        this.products = products;
        this.categories = categories;
        this.results = results;
    }

    @McpResource(uri = "catalog://categories", name = "categories", title = "Product categories",
            description = "All product categories with their codes, names and descriptions.",
            mimeType = "application/json")
    public String categories() {
        return results.read(categories::list);
    }

    @McpResource(uri = "catalog://products/{sku}", name = "product", title = "Product details",
            description = "One product: name, description, category, price, specifications and availability.",
            mimeType = "application/json")
    public String product(String sku) {
        return results.read(() -> products.getBySku(CatalogMcpTools.sku(sku)));
    }

    @McpResource(uri = "catalog://categories/{code}/products", name = "category-products",
            title = "Products of a category",
            description = "The active products of one category (first 50, sorted by name), with price and "
                    + "availability.",
            mimeType = "application/json")
    public String categoryProducts(String code) {
        return results.read(() -> {
            categories.get(code); // an unknown category is "not found", not an empty list
            PageResponse<ProductSummary> found = products.search(code, null, null, null, false,
                    PageRequest.of(0, CATEGORY_PRODUCTS, Sort.by("name")));
            return new ProductSearchResult(found.content(), found.page(), found.totalPages(), found.totalElements());
        });
    }

    /** SKUs that start with what was typed, for {@code catalog://products/{sku}}. */
    @McpComplete(uri = "catalog://products/{sku}")
    public List<String> completeSku(String typed) {
        return products.skusStartingWith(typed == null ? "" : typed.trim().toUpperCase());
    }

    /** Category codes that start with what was typed, for {@code catalog://categories/{code}/products}. */
    @McpComplete(uri = "catalog://categories/{code}/products")
    public List<String> completeCategoryCode(String typed) {
        return categoryCodesStartingWith(categories.list(), typed);
    }

    static List<String> categoryCodesStartingWith(List<CategoryResponse> all, String typed) {
        String prefix = typed == null ? "" : typed.trim().toLowerCase();
        return all.stream()
                .map(CategoryResponse::code)
                .filter(code -> code.startsWith(prefix))
                .limit(MAX_COMPLETIONS)
                .toList();
    }
}
