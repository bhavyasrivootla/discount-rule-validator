package com.discountvalidator.rules;

import com.discountvalidator.model.Coupon;
import java.util.Optional;

public final class ActiveRule implements DiscountRule {
    @Override
    public Optional<Rejection> check(Coupon c, RuleContext ctx) {
        return c.active()
                ? Optional.empty()
                : Optional.of(new Rejection("COUPON_INACTIVE", "Coupon is not active"));
    }
}
