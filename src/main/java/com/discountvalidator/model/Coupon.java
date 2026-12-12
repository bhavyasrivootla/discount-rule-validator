package com.discountvalidator.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Set;

/** A coupon rule configuration (one row of the coupons table). */
public record Coupon(
        long id,
        String code,
        String description,
        DiscountType type,
        BigDecimal value,
        BigDecimal maxDiscount,        // optional cap (mainly for PERCENT), null = no cap
        BigDecimal minOrderAmount,
        LocalDateTime validFrom,
        LocalDateTime validTo,
        int perUserLimit,
        Integer totalUsageLimit,       // null = unlimited
        boolean stackable,
        boolean active,
        Set<String> incompatibleWith   // codes this coupon may never be combined with
) {
    public Coupon withIncompatible(Set<String> codes) {
        return new Coupon(id, code, description, type, value, maxDiscount, minOrderAmount, validFrom,
                validTo, perUserLimit, totalUsageLimit, stackable, active, codes);
    }
}
