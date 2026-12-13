package com.discountvalidator.service;

import com.discountvalidator.model.*;
import com.discountvalidator.rules.*;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.*;

/**
 * Pure business-rule engine (no database, no HTTP) so it is easy to unit-test.
 *
 * Each check is a small, pluggable rule class (see the rules package):
 * - DiscountRule: checks one coupon on its own (active, validity window,
 * minimum order, per-user limit, global limit)
 * - CombinationRule: checks a coupon against one already accepted in this
 * request (stackable, incompatible)
 *
 * Rules run in list order and the first failure becomes the rejection reason.
 * To add a new rule, write a new class and add it to the list in the
 * constructor; no existing code needs to change.
 *
 * Discounts are applied sequentially: each accepted coupon is calculated on the
 * amount that is still payable after earlier coupons. The total discount can
 * never exceed the subtotal.
 */
public final class DiscountEngine {

    private final List<DiscountRule> rules;
    private final List<CombinationRule> combinationRules;

    /** Default rule set, in the same order the engine always used. */
    public DiscountEngine() {
        this(List.of(new ActiveRule(),
                new ValidityWindowRule(),
                new MinOrderAmountRule(),
                new PerUserLimitRule(),
                new GlobalUsageLimitRule()),
                List.of(new StackableRule(),
                        new IncompatibleCouponRule()));
    }

    /** Custom rule set: a new rule is just a new class passed in here. */
    public DiscountEngine(List<DiscountRule> rules, List<CombinationRule> combinationRules) {
        this.rules = List.copyOf(rules);
        this.combinationRules = List.copyOf(combinationRules);
    }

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
        RuleContext ctx = new RuleContext(subtotal, userUsage, totalUsage, now);
        for (DiscountRule rule : rules) {
            Optional<Rejection> failure = rule.check(c, ctx);
            if (failure.isPresent())
                return CouponDecision.rejected(c.code(), c.id(),
                        failure.get().reasonCode(), failure.get().message());
        }
        return null;
    }

    private CouponDecision checkCombination(Coupon c, List<Coupon> accepted) {
        for (Coupon a : accepted) {
            for (CombinationRule rule : combinationRules) {
                Optional<Rejection> failure = rule.check(c, a);
                if (failure.isPresent())
                    return CouponDecision.rejected(c.code(), c.id(),
                            failure.get().reasonCode(), failure.get().message());
            }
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