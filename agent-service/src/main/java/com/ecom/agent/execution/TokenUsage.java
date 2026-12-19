package com.ecom.agent.execution;

/** Tokens used by all model calls of one message together (tool rounds included). Null when unknown. */
public record TokenUsage(Integer inputTokens, Integer outputTokens, Integer totalTokens) {
}
