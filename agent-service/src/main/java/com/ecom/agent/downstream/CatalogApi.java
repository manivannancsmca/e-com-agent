package com.ecom.agent.downstream;

import java.math.BigDecimal;
import java.util.List;

import com.ecom.agent.downstream.DownstreamDtos.Category;
import com.ecom.agent.downstream.DownstreamDtos.Product;
import com.ecom.agent.downstream.DownstreamDtos.ProductPage;

/**
 * Product details, availability and search, from the Inventory &amp; Catalog service. The catalog is public, so
 * no token is passed: every customer may see every product.
 */
public interface CatalogApi {

    ApiResult<Product> getProduct(String sku);

    /**
     * Active products whose name contains {@code query}, in one category and in a price range. Each filter is
     * optional: null means "no filter", so with none every active product is counted. One page, sorted by name.
     *
     * @param page the page number, starting at 0
     */
    ApiResult<ProductPage> searchProducts(String query, String category, BigDecimal minPrice, BigDecimal maxPrice,
            int page);

    /** The product categories: code, name and description. */
    ApiResult<List<Category>> listCategories();
}
