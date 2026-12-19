package com.ecom.order.order;

import jakarta.validation.Valid;

import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.ecom.common.security.CurrentUser;
import com.ecom.common.web.PageResponse;
import com.ecom.order.order.OrderDtos.OrderResponse;
import com.ecom.order.order.OrderDtos.OrderSummary;
import com.ecom.order.order.OrderDtos.PlaceOrderRequest;
import com.ecom.order.order.OrderDtos.UpdateOrderStatusRequest;

/**
 * Orders cannot be deleted: they are financial records. Refunds are in {@code refund.RefundController},
 * cancellation by the customer in {@code cancellation.CancellationController}, and the replacement of a delayed
 * item in {@code replacement.ReplacementController}.
 */
@RestController
@RequestMapping("/api/v1/orders")
public class OrderController {

    /** Tells the client that the answer is the stored one of an earlier request with the same Idempotency-Key. */
    static final String REPLAYED_HEADER = "Idempotent-Replayed";

    private final OrderPlacementService placementService;
    private final IdempotentOrderPlacement idempotentPlacement;
    private final OrderService orderService;

    public OrderController(OrderPlacementService placementService, IdempotentOrderPlacement idempotentPlacement,
            OrderService orderService) {
        this.placementService = placementService;
        this.idempotentPlacement = idempotentPlacement;
        this.orderService = orderService;
    }

    /**
     * With an {@code Idempotency-Key} header (recommended), repeating the request returns the same order instead of
     * placing a second one; see {@link IdempotentOrderPlacement}. Without it, every request places a new order.
     */
    @PostMapping
    @PreAuthorize("hasRole('CUSTOMER')")
    public ResponseEntity<OrderResponse> place(@AuthenticationPrincipal Jwt jwt,
            @RequestHeader(name = IdempotentOrderPlacement.HEADER, required = false) String idempotencyKey,
            @Valid @RequestBody PlaceOrderRequest request) {
        CurrentUser customer = CurrentUser.from(jwt);
        if (idempotencyKey == null) {
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(placementService.placeOrder(customer.userId(), request));
        }
        IdempotentOrderPlacement.Result result = idempotentPlacement.placeOrder(customer, idempotencyKey, request);
        return ResponseEntity.status(HttpStatus.CREATED)
                .header(REPLAYED_HEADER, String.valueOf(result.replayed()))
                .body(result.order());
    }

    /** {@code customerId} is only honoured for staff; customers always get their own orders. */
    @GetMapping
    public PageResponse<OrderSummary> list(@AuthenticationPrincipal Jwt jwt,
            @RequestParam(required = false) Long customerId,
            @RequestParam(required = false) OrderStatus status,
            @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable) {
        return orderService.listOrders(CurrentUser.from(jwt), customerId, status, pageable);
    }

    @GetMapping("/{orderNumber}")
    public OrderResponse get(@AuthenticationPrincipal Jwt jwt, @PathVariable String orderNumber) {
        return orderService.getOrder(CurrentUser.from(jwt), orderNumber);
    }

    @PatchMapping("/{orderNumber}/status")
    @PreAuthorize("hasRole('ADMIN')")
    public OrderResponse updateStatus(@PathVariable String orderNumber,
            @Valid @RequestBody UpdateOrderStatusRequest request) {
        return orderService.updateFulfilmentStatus(orderNumber, request);
    }
}
