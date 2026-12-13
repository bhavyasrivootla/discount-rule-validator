package com.discountvalidator.rules;

import com.discountvalidator.model.Coupon;
import java.util.Optional;

public interface CombinationRule {
    Optional<Rejection> check(Coupon candidate, Coupon accepted);
}
