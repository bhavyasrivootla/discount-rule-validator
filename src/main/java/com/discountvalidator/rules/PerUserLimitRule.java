package com.discountvalidator.rules;

import com.discountvalidator.model.Coupon;
import java.util.Optional;

public final class PerUserLimitRule implements DiscountRule {
    @Override
    public Optional<Rejection> check(Coupon c, RuleContext ctx) {
        int used = ctx.userUsage().getOrDefault(c.code(), 0);
        if (used >= c.perUserLimit())
            return Optional.of(new Rejection("USER_LIMIT_REACHED",
                    "User has already redeemed this coupon " + used + " time(s); limit is " + c.perUserLimit()));
        return Optional.empty();
    }
}
