package com.discountvalidator.model;

import java.math.BigDecimal;
import java.util.List;

public record ValidationResult(String userId, BigDecimal subtotal, BigDecimal totalDiscount,
                               BigDecimal finalAmount, List<CouponDecision> decisions) {
    public boolean anyApplied() { return decisions.stream().anyMatch(CouponDecision::applied); }
    public boolean allApplied() { return !decisions.isEmpty() && decisions.stream().allMatch(CouponDecision::applied); }
}
