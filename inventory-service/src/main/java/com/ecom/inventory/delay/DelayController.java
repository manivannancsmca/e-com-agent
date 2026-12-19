package com.ecom.inventory.delay;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.ecom.inventory.delay.DelayDtos.DelayResponse;
import com.ecom.inventory.delay.DelayDtos.ReportDelayRequest;

/** Delay reports by administrators: the event that starts the out-of-stock replacement workflow. */
@RestController
@RequestMapping("/api/v1/inventory/products/{sku}/delays")
public class DelayController {

    private final DelayService delayService;

    public DelayController(DelayService delayService) {
        this.delayService = delayService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('ADMIN')")
    public DelayResponse report(@AuthenticationPrincipal Jwt jwt, @PathVariable String sku,
            @Valid @RequestBody ReportDelayRequest request) {
        return delayService.report(sku, request, jwt.getSubject());
    }
}
