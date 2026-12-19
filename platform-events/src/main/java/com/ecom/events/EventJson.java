package com.ecom.events;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.cfg.JsonNodeFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * The JSON settings for events, derived from the service's own mapper, so that every service reads and writes
 * events the same way whatever its other JSON settings are.
 */
public final class EventJson {

    private EventJson() {
    }

    public static JsonMapper forEvents(JsonMapper serviceMapper) {
        return serviceMapper.rebuild()
                // Money stays exact: 149.00 is read as the decimal 149.00, never as a floating-point number.
                .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .disable(JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES)
                // A newer producer may add fields; older readers ignore them.
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .build();
    }
}
