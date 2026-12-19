package com.ecom.logging.sample;

import org.springframework.stereotype.Component;

/** Neither @Service nor @RestController: the aspect leaves it alone. */
@Component
public class SampleHelper {

    public String help() {
        return "help";
    }
}
