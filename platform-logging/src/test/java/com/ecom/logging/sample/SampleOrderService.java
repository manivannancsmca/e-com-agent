package com.ecom.logging.sample;

import org.springframework.stereotype.Service;

/** A business service for the tests: no logging statements of its own, the aspect does the logging. */
@Service
public class SampleOrderService {

    public String placeOrder(String customerPassword) {
        return "ORD-1";
    }

    public void slowOperation() throws InterruptedException {
        Thread.sleep(150);
    }

    public void findMissingOrder() {
        throw new SampleNotFoundException("Order ORD-9 was not found");
    }

    public void brokenOperation() {
        throw new IllegalStateException("Stock is negative");
    }
}
