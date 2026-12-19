package com.ecom.inventory.stock;

import jakarta.validation.Valid;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.ecom.inventory.stock.StockDtos.AdjustStockRequest;
import com.ecom.inventory.stock.StockDtos.StockResponse;

/** Detailed stock figures (on hand / reserved) are internal; customers see availability on the product page. */
@RestController
@RequestMapping("/api/v1/inventory/stock")
public class StockController {

    private final StockService stockService;

    public StockController(StockService stockService) {
        this.stockService = stockService;
    }

    @GetMapping("/{sku}")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPERVISOR', 'SERVICE')")
    public StockResponse get(@PathVariable String sku) {
        return stockService.getStock(sku);
    }

    @PutMapping("/{sku}")
    @PreAuthorize("hasRole('ADMIN')")
    public StockResponse adjust(@PathVariable String sku, @Valid @RequestBody AdjustStockRequest request) {
        return stockService.adjust(sku, request);
    }
}
