package com.ecom.agent.usage;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.ZoneId;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import com.ecom.agent.usage.UsageLimits.Policy;
import com.ecom.agent.usage.UsageLimits.Refusal;
import com.ecom.agent.usage.UsageLimits.Totals;
import com.ecom.agent.usage.UsageProperties.Limits;

/** The limit rules, one by one: order, boundaries and switches. */
class UsageLimitsTest {

    private static final Limits LIMITS = new Limits(5, 50, 100, 1000, 10_000, 100_000, new BigDecimal("20.00"));
    private static final Policy ACTIVE = new Policy(false, true, LIMITS);
    private static final Totals NOTHING_USED = totals(0, 0, 0, 0, 0, 0, "0");
    private static final long RESERVED_TOKENS = 1_100;
    private static final BigDecimal RESERVED_COST = new BigDecimal("1.50");
    private static final ZoneId ZONE = ZoneId.of("Europe/Berlin");

    @Test
    void aRequestWithinEveryLimitIsAllowed() {
        assertThat(check(ACTIVE, NOTHING_USED)).isNull();
        assertThat(check(ACTIVE, totals(4, 49, 99, 999, 8_900, 98_900, "18.50"))).isNull();
    }

    @Test
    void aSuspendedCustomerIsRefusedBeforeAnyOtherCheck() {
        Refusal refusal = check(new Policy(true, true, LIMITS), totals(5, 50, 100, 1000, 10_000, 100_000, "20"));

        assertThat(refusal.status()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(refusal.code()).isEqualTo("AI_CHAT_SUSPENDED");
        assertThat(refusal.limitType()).isEqualTo("ACCOUNT_SUSPENDED");
        assertThat(refusal.limit()).isNull();
    }

    @Test
    void theRequestsPerMinuteAndPerHourAreRateLimits() {
        Refusal minute = check(ACTIVE, totals(5, 5, 5, 5, 0, 0, "0"));
        assertThat(minute.status()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(minute.code()).isEqualTo("AI_RATE_LIMIT_EXCEEDED");
        assertThat(minute.limitType()).isEqualTo("REQUESTS_PER_MINUTE");
        assertThat(minute.limit()).isEqualTo(5);
        assertThat(minute.used()).isEqualTo(5L);
        assertThat(minute.remaining()).isEqualTo(0L);
        assertThat(minute.message()).isEqualTo("You have reached the limit of assistant messages per minute (5). "
                + "Please wait a minute and try again.");

        Refusal hour = check(ACTIVE, totals(0, 50, 50, 50, 0, 0, "0"));
        assertThat(hour.code()).isEqualTo("AI_RATE_LIMIT_EXCEEDED");
        assertThat(hour.limitType()).isEqualTo("REQUESTS_PER_HOUR");
    }

    @Test
    void requestBudgetsCountRequestsAndSayWhenTheyRenew() {
        Refusal daily = check(ACTIVE, totals(0, 0, 100, 100, 0, 0, "0"));
        assertThat(daily.code()).isEqualTo("AI_BUDGET_EXCEEDED");
        assertThat(daily.limitType()).isEqualTo("DAILY_REQUESTS");
        assertThat(daily.message()).isEqualTo("You have reached today's limit of assistant messages (100). It renews "
                + "at midnight (Europe/Berlin).");

        Refusal monthly = check(ACTIVE, totals(0, 0, 0, 1000, 0, 0, "0"));
        assertThat(monthly.limitType()).isEqualTo("MONTHLY_REQUESTS");
        assertThat(monthly.message()).contains("1st of next month (Europe/Berlin)");
    }

    @Test
    void tokenBudgetsNeedRoomForTheWholeReservation() {
        // 8,900 used + 1,100 reserved = 10,000: exactly the limit, allowed.
        assertThat(check(ACTIVE, totals(0, 0, 0, 0, 8_900, 8_900, "0"))).isNull();

        Refusal daily = check(ACTIVE, totals(0, 0, 0, 0, 8_901, 8_901, "0"));
        assertThat(daily.code()).isEqualTo("AI_BUDGET_EXCEEDED");
        assertThat(daily.limitType()).isEqualTo("DAILY_TOKENS");
        assertThat(daily.limit()).isEqualTo(10_000L);
        assertThat(daily.used()).isEqualTo(8_901L);
        assertThat(daily.remaining()).isEqualTo(1_099L);
        assertThat(daily.message()).contains("8,901 of 10,000 tokens");

        Refusal monthly = check(ACTIVE, totals(0, 0, 0, 0, 0, 99_000, "0"));
        assertThat(monthly.limitType()).isEqualTo("MONTHLY_TOKENS");
    }

    @Test
    void theCostBudgetNeedsRoomForTheReservedCost() {
        assertThat(check(ACTIVE, totals(0, 0, 0, 0, 0, 0, "18.50"))).isNull();

        Refusal cost = check(ACTIVE, totals(0, 0, 0, 0, 0, 0, "18.51"));
        assertThat(cost.code()).isEqualTo("AI_BUDGET_EXCEEDED");
        assertThat(cost.limitType()).isEqualTo("MONTHLY_COST");
        assertThat(cost.limit()).isEqualTo(new BigDecimal("20.00"));
        assertThat(cost.remaining()).isEqualTo(new BigDecimal("1.49"));
        assertThat(cost.message()).contains("18.51 of 20.00 USD");
    }

    @Test
    void theFirstLimitReachedIsReported() {
        Refusal refusal = check(ACTIVE, totals(5, 50, 100, 1000, 10_000, 100_000, "20"));

        assertThat(refusal.limitType()).isEqualTo("REQUESTS_PER_MINUTE");
    }

    @Test
    void switchedOffLimitsAreNotChecked() {
        Totals everythingUsed = totals(5, 50, 100, 1000, 10_000, 100_000, "20");

        // Rate limits off: the budget still applies.
        assertThat(UsageLimits.check(ACTIVE, everythingUsed, RESERVED_TOKENS, RESERVED_COST, false, true, "USD",
                ZONE).limitType()).isEqualTo("DAILY_REQUESTS");
        // Budget off for everyone: only the rate limits apply.
        assertThat(UsageLimits.check(ACTIVE, totals(0, 0, 100, 1000, 10_000, 100_000, "20"), RESERVED_TOKENS,
                RESERVED_COST, true, false, "USD", ZONE)).isNull();
        // Budget off for this customer only: the same.
        Policy noBudget = new Policy(false, false, LIMITS);
        assertThat(check(noBudget, totals(0, 0, 100, 1000, 10_000, 100_000, "20"))).isNull();
        assertThat(check(noBudget, everythingUsed).limitType()).isEqualTo("REQUESTS_PER_MINUTE");
        // Everything off: still refused when suspended (an administrator's decision, not a limit).
        assertThat(UsageLimits.check(new Policy(true, true, LIMITS), NOTHING_USED, RESERVED_TOKENS, RESERVED_COST,
                false, false, "USD", ZONE).limitType()).isEqualTo("ACCOUNT_SUSPENDED");
    }

    private static Refusal check(Policy policy, Totals used) {
        return UsageLimits.check(policy, used, RESERVED_TOKENS, RESERVED_COST, true, true, "USD", ZONE);
    }

    private static Totals totals(long minute, long hour, long today, long month, long tokensToday,
            long tokensMonth, String cost) {
        return new Totals(minute, hour, today, month, tokensToday, tokensMonth, new BigDecimal(cost), 0);
    }
}
