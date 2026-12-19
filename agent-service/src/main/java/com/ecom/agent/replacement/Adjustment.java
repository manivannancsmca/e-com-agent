package com.ecom.agent.replacement;

import java.math.BigDecimal;

/**
 * What happens to the price difference when the customer takes an alternative (business decision, M1): a cheaper
 * alternative is refunded, a dearer one is paid by the shop. The Order service applies this rule again when the
 * item is swapped; here it is only used to describe the options.
 */
public enum Adjustment {
    /** Cheaper: the difference is paid back to the customer. */
    REFUND,
    /** Dearer: the shop pays the difference, the customer pays nothing extra. */
    ABSORBED,
    /** Same price. */
    NONE;

    /** @param priceDifference the alternative's unit price minus the price the customer paid */
    public static Adjustment of(BigDecimal priceDifference) {
        int sign = priceDifference.signum();
        return sign < 0 ? REFUND : sign > 0 ? ABSORBED : NONE;
    }
}
