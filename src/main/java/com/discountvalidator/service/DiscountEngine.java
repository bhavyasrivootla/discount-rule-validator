package com.discountvalidator.service;

import com.discountvalidator.model.*;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.*;

/**
 * Pure business-rule engine (no database, no HTTP) so it is easy to unit-test.
 *
 * Rules, evaluated per coupon in the order the codes were submitted:
 * 1. coupon exists and is active
 * 2. validity window (validFrom <= now <= validTo)
 * 3. minimum order amount (checked against the ORIGINAL cart subtotal)
 * 4. per-user usage limit (from redemption history)
 * 5. global usage limit (optional)
 * 6. combination rules vs. coupons already accepted in this request:
 * - both coupons must be stackable
 * - neither may list the other as incompatible
 *
 * Discounts are applied sequentially: each accepted coupon is calculated on the
 * amount that
 * is still payable after earlier coupons. The total discount can never exceed
 * the subtotal.
 */
public final class DiscountEngine {

    public ValidationResult evaluate(Cart cart,
            List<String> requestedCodes,
            Map<String, Coupon> couponsByCode,
            Map<String, Integer> userUsage,
            Map<String, Integer> totalUsage,
            LocalDateTime now) {

        BigDecimal subtotal = cart.subtotal().setScale(2, RoundingMode.HALF_UP);
        BigDecimal running = subtotal;
        List<Coupon> accepted = new ArrayList<>();
        List<CouponDecision> decisions = new ArrayList<>();
        Set<String> seen = new HashSet<>();

        for (String code : requestedCodes) {
            if (!seen.add(code)) {
                decisions.add(CouponDecision.rejected(code, null, "DUPLICATE_CODE_IN_REQUEST",
                        "Code was submitted more than once"));
                continue;
            }
            Coupon c = couponsByCode.get(code);
            if (c == null) {
                decisions.add(CouponDecision.rejected(code, null, "COUPON_NOT_FOUND", "Coupon code does not exist"));
                continue;
            }

            CouponDecision failure = checkIndividualRules(c, subtotal, userUsage, totalUsage, now);
            if (failure == null)
                failure = checkCombination(c, accepted);
            if (failure != null) {
                decisions.add(failure);
                continue;
            }

            BigDecimal discount = calculate(c, running);
            running = running.subtract(discount);
            accepted.add(c);
            decisions.add(CouponDecision.accepted(c, discount));
        }

        BigDecimal total = subtotal.subtract(running);
        return new ValidationResult(cart.userId(), subtotal, total, running, decisions);
    }

    public static final int MAX_BEST_CODES = 8;

    public ValidationResult evaluateBest(Cart cart,
            List<String> requestedCodes,
            Map<String, Coupon> couponsByCode,
            Map<String, Integer> userUsage,
            Map<String, Integer> totalUsage,
            LocalDateTime now) {
        BigDecimal subtotal = cart.subtotal().setScale(2, RoundingMode.HALF_UP);
        List<Coupon> candidates = new ArrayList<>();
        List<CouponDecision> failures = new ArrayList<>();
        Set<String> seen = new HashSet<>();

        for (String code : requestedCodes) {
            if (!seen.add(code)) {
                failures.add(CouponDecision.rejected(code, null, "DUPLICATE_CODE_IN_REQUEST",
                        "Code was submitted more than once"));
                continue;
            }
            Coupon c = couponsByCode.get(code);
            if (c == null) {
                failures.add(CouponDecision.rejected(code, null, "COUPON_NOT_FOUND", "Coupon code does not exist"));
                continue;
            }
            CouponDecision f = checkIndividualRules(c, subtotal, userUsage, totalUsage, now);
            if (f != null)
                failures.add(f);
            else
                candidates.add(c);
        }

        Best best = new Best();
        search(candidates, new ArrayList<>(), new ArrayList<>(), subtotal, subtotal, best);

        List<CouponDecision> decisions = new ArrayList<>();
        for (int i = 0; i < best.coupons.size(); i++)
            decisions.add(CouponDecision.accepted(best.coupons.get(i), best.discounts.get(i)));
        for (Coupon c : candidates) {
            if (!best.coupons.contains(c))
                decisions.add(CouponDecision.rejected(c.code(), c.id(), "NOT_IN_BEST_COMBINATION",
                        "A different combination of your coupons gives a bigger discount"));
        }
        decisions.addAll(failures);

        BigDecimal total = best.coupons.isEmpty() ? BigDecimal.ZERO.setScale(2) : best.total;
        return new ValidationResult(cart.userId(), subtotal, total, subtotal.subtract(total), decisions);
    }

    private static final class Best {
        BigDecimal total = BigDecimal.valueOf(-1);
        List<Coupon> coupons = new ArrayList<>();
        List<BigDecimal> discounts = new ArrayList<>();
    }

    private void search(List<Coupon> candidates, List<Coupon> chosen, List<BigDecimal> discounts,
            BigDecimal running, BigDecimal subtotal, Best best) {
        if (!chosen.isEmpty()) {
            BigDecimal total = subtotal.subtract(running);
            int cmp = total.compareTo(best.total);
            if (cmp > 0 || (cmp == 0 && chosen.size() < best.coupons.size())) {
                best.total = total;
                best.coupons = new ArrayList<>(chosen);
                best.discounts = new ArrayList<>(discounts);
            }
        }
        for (Coupon c : candidates) {
            if (chosen.contains(c) || checkCombination(c, chosen) != null)
                continue;
            BigDecimal d = calculate(c, running);
            chosen.add(c);
            discounts.add(d);
            search(candidates, chosen, discounts, running.subtract(d), subtotal, best);
            chosen.remove(chosen.size() - 1);
            discounts.remove(discounts.size() - 1);
        }
    }

    private CouponDecision checkIndividualRules(Coupon c, BigDecimal subtotal, Map<String, Integer> userUsage,
            Map<String, Integer> totalUsage, LocalDateTime now) {
        if (!c.active())
            return CouponDecision.rejected(c.code(), c.id(), "COUPON_INACTIVE", "Coupon is not active");
        if (now.isBefore(c.validFrom()))
            return CouponDecision.rejected(c.code(), c.id(), "COUPON_NOT_YET_VALID",
                    "Coupon is valid from " + c.validFrom());
        if (now.isAfter(c.validTo()))
            return CouponDecision.rejected(c.code(), c.id(), "COUPON_EXPIRED", "Coupon expired on " + c.validTo());
        if (subtotal.compareTo(c.minOrderAmount()) < 0)
            return CouponDecision.rejected(c.code(), c.id(), "MIN_ORDER_NOT_MET",
                    "Minimum order amount is " + c.minOrderAmount().toPlainString()
                            + " but cart subtotal is " + subtotal.toPlainString());
        int used = userUsage.getOrDefault(c.code(), 0);
        if (used >= c.perUserLimit())
            return CouponDecision.rejected(c.code(), c.id(), "USER_LIMIT_REACHED",
                    "User has already redeemed this coupon " + used + " time(s); limit is " + c.perUserLimit());
        if (c.totalUsageLimit() != null && totalUsage.getOrDefault(c.code(), 0) >= c.totalUsageLimit())
            return CouponDecision.rejected(c.code(), c.id(), "GLOBAL_LIMIT_REACHED",
                    "Coupon has reached its total redemption limit");
        return null;
    }

    private CouponDecision checkCombination(Coupon c, List<Coupon> accepted) {
        for (Coupon a : accepted) {
            if (!a.stackable() || !c.stackable()) {
                String who = !a.stackable() ? a.code() : c.code();
                return CouponDecision.rejected(c.code(), c.id(), "COMBINATION_NOT_ALLOWED",
                        who + " cannot be combined with other coupons");
            }
            if (c.incompatibleWith().contains(a.code()) || a.incompatibleWith().contains(c.code()))
                return CouponDecision.rejected(c.code(), c.id(), "COMBINATION_NOT_ALLOWED",
                        c.code() + " cannot be combined with " + a.code());
        }
        return null;
    }

    static BigDecimal calculate(Coupon c, BigDecimal payable) {
        BigDecimal d = c.type() == DiscountType.PERCENT
                ? payable.multiply(c.value()).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP)
                : c.value();
        if (c.maxDiscount() != null && d.compareTo(c.maxDiscount()) > 0)
            d = c.maxDiscount();
        if (d.compareTo(payable) > 0)
            d = payable;
        return d.setScale(2, RoundingMode.HALF_UP);
    }
}
