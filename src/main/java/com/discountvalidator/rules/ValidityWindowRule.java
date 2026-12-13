package com.discountvalidator.rules;

import com.discountvalidator.model.Coupon;
import java.util.Optional;

public final class ValidityWindowRule implements DiscountRule {
    @Override
    public Optional<Rejection> check(Coupon c, RuleContext ctx) {
        if (ctx.now().isBefore(c.validFrom()))
            return Optional.of(new Rejection("COUPON_NOT_YET_VALID", "Coupon is valid from " + c.validFrom()));
        if (ctx.now().isAfter(c.validTo()))
            return Optional.of(new Rejection("COUPON_EXPIRED", "Coupon expired on " + c.validTo()));
        return Optional.empty();
    }
}
