package com.discountvalidator.model;

import java.math.BigDecimal;

/** Outcome for one requested coupon code. */
public record CouponDecision(String code, Long couponId, boolean applied, BigDecimal discount,
                             String reasonCode, String message) {
    public static CouponDecision accepted(Coupon c, BigDecimal discount) {
        return new CouponDecision(c.code(), c.id(), true, discount, "OK", "Coupon applied");
    }
    public static CouponDecision rejected(String code, Long id, String reason, String message) {
        return new CouponDecision(code, id, false, BigDecimal.ZERO.setScale(2), reason, message);
    }
}
