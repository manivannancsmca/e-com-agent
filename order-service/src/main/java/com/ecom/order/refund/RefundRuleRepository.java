package com.ecom.order.refund;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface RefundRuleRepository extends JpaRepository<RefundRule, String> {

    /** The rule for a category, or the default rule when the category has none. Empty if neither exists. */
    default Optional<RefundRule> findApplicable(String categoryCode) {
        return findById(categoryCode).or(() -> findById(RefundRule.DEFAULT_CATEGORY));
    }
}
