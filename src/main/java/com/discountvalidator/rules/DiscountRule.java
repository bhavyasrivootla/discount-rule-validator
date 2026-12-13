package com.discountvalidator.rules;

import com.discountvalidator.model.Coupon;
import java.util.Optional;

public interface DiscountRule {
    Optional<Rejection> check(Coupon coupon, RuleContext ctx);
}
