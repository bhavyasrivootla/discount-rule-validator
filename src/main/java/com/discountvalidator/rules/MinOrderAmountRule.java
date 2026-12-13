package com.discountvalidator.rules;

import com.discountvalidator.model.Coupon;
import java.util.Optional;

public final class MinOrderAmountRule implements DiscountRule {
    @Override
    public Optional<Rejection> check(Coupon c, RuleContext ctx) {
        if (ctx.subtotal().compareTo(c.minOrderAmount()) < 0)
            return Optional.of(new Rejection("MIN_ORDER_NOT_MET",
                    "Minimum order amount is " + c.minOrderAmount().toPlainString()
                            + " but cart subtotal is " + ctx.subtotal().toPlainString()));
        return Optional.empty();
    }
}
