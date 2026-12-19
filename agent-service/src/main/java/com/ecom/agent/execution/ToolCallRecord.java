package com.ecom.agent.execution;

import java.util.Map;

/**
 * One tool call made by the model during an agent execution.
 *
 * @param tool       tool name, e.g. getOrderDetails
 * @param arguments  the arguments after validation (order number, SKU, ...)
 * @param outcome    OK, or the error code the tool returned to the model (ORDER_NOT_FOUND, INVALID_ARGUMENT, ...)
 * @param durationMs how long the tool took, including the call to the other service
 */
public record ToolCallRecord(String tool, Map<String, String> arguments, String outcome, long durationMs) {
}
