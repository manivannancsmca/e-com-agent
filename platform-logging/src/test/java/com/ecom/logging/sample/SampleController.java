package com.ecom.logging.sample;

import org.springframework.web.bind.annotation.RestController;

@RestController
public class SampleController {

    public String getOrder() {
        return "ORD-1";
    }
}
