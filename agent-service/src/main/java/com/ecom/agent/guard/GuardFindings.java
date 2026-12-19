package com.ecom.agent.guard;

/**
 * Where a guard noticed something. Recorded on the execution as "SOURCE:rule" (for example
 * "POLICY_EXCERPT:ignore-instructions"), logged, counted in the {@code agent.guard.findings} metric and stored in
 * {@code agent_executions.guard_findings}.
 */
public final class GuardFindings {

    /** The customer's message contains instructions for the model. Recorded only; the backend rules still apply. */
    public static final String CUSTOMER_MESSAGE = "CUSTOMER_MESSAGE";
    /** A policy excerpt (RAG) contains instructions; it was withheld from the model. */
    public static final String POLICY_EXCERPT = "POLICY_EXCERPT";
    /** A product text from the catalog contains instructions; it was withheld from the model. */
    public static final String PRODUCT_TEXT = "PRODUCT_TEXT";
    /** The model's answer claimed something the backend did not do; it was replaced ({@link ReplyGuard}). */
    public static final String REPLY = "REPLY";

    private GuardFindings() {
    }
}
