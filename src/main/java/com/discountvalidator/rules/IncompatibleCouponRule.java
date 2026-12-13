package com.discountvalidator.rules;

import com.discountvalidator.model.Coupon;
import java.util.Optional;

public final class IncompatibleCouponRule implements CombinationRule {
    @Override
    public Optional<Rejection> check(Coupon candidate, Coupon accepted) {
        if (candidate.incompatibleWith().contains(accepted.code())
                || accepted.incompatibleWith().contains(candidate.code()))
            return Optional.of(new Rejection("COMBINATION_NOT_ALLOWED",
                    candidate.code() + " cannot be combined with " + accepted.code()));
        return Optional.empty();
    }
}
