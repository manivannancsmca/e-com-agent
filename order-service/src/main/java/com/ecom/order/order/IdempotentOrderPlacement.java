package com.ecom.order.order;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.ecom.common.exception.ApiException;
import com.ecom.common.exception.BusinessRuleException;
import com.ecom.common.exception.ConflictException;
import com.ecom.common.exception.DownstreamServiceException;
import com.ecom.common.exception.InvalidRequestException;
import com.ecom.common.security.CurrentUser;
import com.ecom.order.idempotency.IdempotencyRecord;
import com.ecom.order.idempotency.IdempotencyRecordRepository;
import com.ecom.order.idempotency.ReplayedErrorException;
import com.ecom.order.order.OrderDtos.PlaceOrderRequest;

/**
 * Placing an order with an {@code Idempotency-Key} header (BRD NFR-2): the same request sent again, for example
 * after a network timeout, returns the original answer instead of creating a second order and a second charge.
 *
 * <ol>
 *   <li>Save an IN_PROGRESS record for (customer, PLACE_ORDER, key). The unique key in the database makes this the
 *       only request that runs, even when two arrive at the same moment.</li>
 *   <li>If a record already exists, answer from it: the same order (COMPLETED), the same error (FAILED), or
 *       409 while the first request is still running. A key reused for a different request is refused (422).</li>
 *   <li>Otherwise place the order and store the outcome.</li>
 * </ol>
 *
 * <p>One exception: when the order failed with 503 (Inventory unreachable, stock not confirmed), placing it undid
 * everything before answering (stock released, payment refunded, order cancelled). The record is then removed, so
 * the customer may send the same request again with the same key. An unexpected error keeps the record as FAILED
 * with an "outcome unknown" message: then nobody can be sure whether the order went through, so it must not be
 * placed again automatically.
 */
@Service
public class IdempotentOrderPlacement {

    public static final String HEADER = "Idempotency-Key";
    static final String OPERATION = "PLACE_ORDER";
    static final String OUTCOME_UNKNOWN = "ORDER_OUTCOME_UNKNOWN";

    private static final Logger log = LoggerFactory.getLogger(IdempotentOrderPlacement.class);
    private static final Pattern VALID_KEY = Pattern.compile("[A-Za-z0-9_\\-:.]{8,100}");

    /** The order, and whether it is the stored answer of an earlier request. */
    public record Result(OrderDtos.OrderResponse order, boolean replayed) {
    }

    private final OrderPlacementService placement;
    private final OrderService orders;
    private final IdempotencyRecordRepository records;
    private final TransactionTemplate transaction;
    private final Clock clock;

    public IdempotentOrderPlacement(OrderPlacementService placement, OrderService orders,
            IdempotencyRecordRepository records, PlatformTransactionManager transactionManager, Clock clock) {
        this.placement = placement;
        this.orders = orders;
        this.records = records;
        this.transaction = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    public Result placeOrder(CurrentUser customer, String idempotencyKey, PlaceOrderRequest request) {
        if (!VALID_KEY.matcher(idempotencyKey).matches()) {
            throw new InvalidRequestException("INVALID_IDEMPOTENCY_KEY", "The Idempotency-Key header must be 8 to "
                    + "100 letters, digits or the characters - _ : . (a UUID is a good choice).");
        }
        String hash = hash(request);
        Long recordId = tryStart(customer.userId(), idempotencyKey, hash);
        if (recordId == null) {
            return replay(customer, idempotencyKey, hash);
        }

        OrderDtos.OrderResponse order;
        try {
            order = placement.placeOrder(customer.userId(), request);
        } catch (DownstreamServiceException e) {
            transaction.executeWithoutResult(status -> records.deleteById(recordId));
            throw e;
        } catch (ApiException e) {
            finish(recordId, record -> record.failed(e.getStatus().value(), e.getCode(), e.getMessage(),
                    now()));
            throw e;
        } catch (RuntimeException e) {
            finish(recordId, record -> record.failed(HttpStatus.INTERNAL_SERVER_ERROR.value(), OUTCOME_UNKNOWN,
                    "We could not confirm whether this order was placed. Please check your orders before ordering "
                            + "again.", now()));
            throw e;
        }
        finish(recordId, record -> record.completed(HttpStatus.CREATED.value(), order.orderNumber(), now()));
        return new Result(order, false);
    }

    /** @return the id of the new IN_PROGRESS record, or null when this key was used before */
    private Long tryStart(long customerId, String key, String hash) {
        try {
            return transaction.execute(status -> records.saveAndFlush(
                    IdempotencyRecord.start(customerId, OPERATION, key, hash, now())).getId());
        } catch (DataIntegrityViolationException duplicateKey) {
            return null;
        }
    }

    private Result replay(CurrentUser customer, String key, String hash) {
        IdempotencyRecord record = records.findByCustomerIdAndOperationAndIdempotencyKey(customer.userId(),
                OPERATION, key).orElse(null);
        if (record == null || record.getStatus() == IdempotencyRecord.Status.IN_PROGRESS) {
            // null: the first request failed with 503 a moment ago and its record was just removed.
            throw new ConflictException("IDEMPOTENCY_KEY_IN_USE", "A request with this Idempotency-Key is still "
                    + "being processed. Wait a moment and send it again.");
        }
        if (!record.getRequestHash().equals(hash)) {
            throw new BusinessRuleException("IDEMPOTENCY_KEY_REUSED", "This Idempotency-Key was already used for "
                    + "a different order. Use a new key for a new order.");
        }
        log.info("Order request with a repeated Idempotency-Key answered from record {} ({})", record.getId(),
                record.getStatus());
        if (record.getStatus() == IdempotencyRecord.Status.FAILED) {
            throw new ReplayedErrorException(record.getResponseStatus(), record.getErrorCode(),
                    record.getErrorMessage());
        }
        return new Result(orders.getOrder(customer, record.getResourceRef()), true);
    }

    private void finish(long recordId, Consumer<IdempotencyRecord> change) {
        transaction.executeWithoutResult(status -> change.accept(records.findById(recordId).orElseThrow()));
    }

    /** The same products and quantities in the same order give the same hash. */
    static String hash(PlaceOrderRequest request) {
        String canonical = request.items().stream()
                .map(item -> item.sku().strip() + "*" + item.quantity())
                .collect(Collectors.joining(","));
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is always available in the JDK", e);
        }
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
