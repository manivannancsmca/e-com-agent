package com.ecom.inventory.stock;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ecom.common.exception.NotFoundException;
import com.ecom.inventory.catalog.Product;
import com.ecom.inventory.catalog.ProductRepository;
import com.ecom.inventory.stock.StockDtos.AdjustStockRequest;
import com.ecom.inventory.stock.StockDtos.StockResponse;

/** Reading and correcting stock levels. */
@Service
public class StockService {

    private final StockLevelRepository stockLevels;
    private final ProductRepository products;

    public StockService(StockLevelRepository stockLevels, ProductRepository products) {
        this.stockLevels = stockLevels;
        this.products = products;
    }

    @Transactional(readOnly = true)
    public StockResponse getStock(String sku) {
        Product product = findProduct(sku);
        return toResponse(sku, stockLevels.findById(product.getId()).orElseThrow());
    }

    @Transactional
    public StockResponse adjust(String sku, AdjustStockRequest request) {
        Product product = findProduct(sku);
        StockLevel stock = stockLevels.findByIdForUpdate(product.getId()).orElseThrow();
        stock.adjust(request.onHand(), request.expectedRestockDate());
        return toResponse(sku, stock);
    }

    private Product findProduct(String sku) {
        return products.findBySku(sku)
                .orElseThrow(() -> new NotFoundException("PRODUCT_NOT_FOUND", "Unknown SKU " + sku));
    }

    private static StockResponse toResponse(String sku, StockLevel stock) {
        return new StockResponse(sku, stock.getOnHand(), stock.getReserved(), stock.available(),
                stock.getExpectedRestockDate());
    }
}
