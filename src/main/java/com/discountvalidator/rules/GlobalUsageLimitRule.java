package com.discountvalidator.rules;

import com.discountvalidator.model.Coupon;
import java.util.Optional;

public final class GlobalUsageLimitRule implements DiscountRule {
    @Override
    public Optional<Rejection> check(Coupon c, RuleContext ctx) {
        if (c.totalUsageLimit() != null && ctx.totalUsage().getOrDefault(c.code(), 0) >= c.totalUsageLimit())
            return Optional.of(new Rejection("GLOBAL_LIMIT_REACHED",
                    "Coupon has reached its total redemption limit"));
        return Optional.empty();
    }
}
