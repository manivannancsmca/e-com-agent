package com.ecom.logging.sample;

import org.springframework.stereotype.Service;

/** Calls another service, to check that an exception passing through both is logged once. */
@Service
public class SampleCheckoutService {

    private final SampleOrderService orders;

    public SampleCheckoutService(SampleOrderService orders) {
        this.orders = orders;
    }

    public void checkout() {
        orders.brokenOperation();
    }
}
