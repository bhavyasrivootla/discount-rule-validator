package com.discountvalidator.rules;

import com.discountvalidator.model.Coupon;
import java.util.Optional;

public final class StackableRule implements CombinationRule {
    @Override
    public Optional<Rejection> check(Coupon candidate, Coupon accepted) {
        if (!accepted.stackable() || !candidate.stackable()) {
            String who = !accepted.stackable() ? accepted.code() : candidate.code();
            return Optional.of(new Rejection("COMBINATION_NOT_ALLOWED",
                    who + " cannot be combined with other coupons"));
        }
        return Optional.empty();
    }
}
