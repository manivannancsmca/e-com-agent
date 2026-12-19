package com.ecom.agent.downstream;

/**
 * The outcome of one call to another service: either its response, or an error the agent can explain.
 * Tools never throw on an expected failure such as "order not found": they tell the model what happened.
 *
 * @param body  the response, when {@code error} is null
 * @param error what went wrong, when the call did not succeed
 */
public record ApiResult<T>(T body, ApiError error) {

    public static <T> ApiResult<T> ok(T body) {
        return new ApiResult<>(body, null);
    }

    public static <T> ApiResult<T> failed(ApiError error) {
        return new ApiResult<>(null, error);
    }

    public boolean isOk() {
        return error == null;
    }

    /**
     * @param status  HTTP status from the service (503 when it could not be reached)
     * @param code    the service's machine-readable code, e.g. ORDER_NOT_FOUND or RETURN_WINDOW_EXPIRED
     * @param message a sentence that can be shown to the customer
     */
    public record ApiError(int status, String code, String message) {

        public static final String UNAVAILABLE = "SERVICE_UNAVAILABLE";

        public boolean isUnavailable() {
            return UNAVAILABLE.equals(code);
        }
    }
}
