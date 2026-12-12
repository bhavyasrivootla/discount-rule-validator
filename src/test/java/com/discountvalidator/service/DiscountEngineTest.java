package com.discountvalidator.service;

import com.discountvalidator.model.*;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Pure rule-engine tests: no database, no HTTP. */
class DiscountEngineTest {
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 12, 10, 0);
    private final DiscountEngine engine = new DiscountEngine();

    // ---------------------------------------------------------------- helpers
    private static Coupon coupon(String code, DiscountType type, String value, String max, String min,
                                 boolean stackable, LocalDateTime from, LocalDateTime to, String... incompatible) {
        return new Coupon(1, code, "", type, new BigDecimal(value), max == null ? null : new BigDecimal(max),
                new BigDecimal(min), from, to, 1, null, stackable, true, Set.of(incompatible));
    }

    private static Coupon valid(String code, DiscountType type, String value, String max, String min, boolean stackable) {
        return coupon(code, type, value, max, min, stackable, NOW.minusDays(1), NOW.plusDays(1));
    }

    private static Cart cart(String subtotal) { return new Cart("u1", List.of(), new BigDecimal(subtotal)); }

    private static Map<String, Coupon> byCode(Coupon... coupons) {
        Map<String, Coupon> m = new HashMap<>();
        for (Coupon c : coupons) m.put(c.code(), c);
        return m;
    }

    private ValidationResult run(String subtotal, List<String> codes, Map<String, Coupon> coupons,
                                 Map<String, Integer> userUsage, Map<String, Integer> totalUsage) {
        return engine.evaluate(cart(subtotal), codes, coupons, userUsage, totalUsage, NOW);
    }

    private ValidationResult run(String subtotal, List<String> codes, Map<String, Coupon> coupons) {
        return run(subtotal, codes, coupons, Map.of(), Map.of());
    }

    private static String reason(ValidationResult r, int index) { return r.decisions().get(index).reasonCode(); }

    // ---------------------------------------------------------------- calculation
    @Test @DisplayName("percent discount is capped by maxDiscount")
    void percentIsCapped() {
        ValidationResult r = run("5000", List.of("P10"), byCode(valid("P10", DiscountType.PERCENT, "10", "100", "0", false)));
        assertEquals("100.00", r.totalDiscount().toPlainString());
    }

    @Test @DisplayName("percent discount below the cap is not changed")
    void percentBelowCap() {
        ValidationResult r = run("600", List.of("P10"), byCode(valid("P10", DiscountType.PERCENT, "10", "100", "0", false)));
        assertEquals("60.00", r.totalDiscount().toPlainString());
    }

    @Test @DisplayName("discount can never exceed the subtotal")
    void neverNegative() {
        ValidationResult r = run("150", List.of("F200"), byCode(valid("F200", DiscountType.FLAT, "200", null, "0", true)));
        assertEquals("0.00", r.finalAmount().toPlainString());
        assertEquals("150.00", r.totalDiscount().toPlainString());
    }

    // ---------------------------------------------------------------- single-coupon rules
    @Test @DisplayName("minimum order amount not met")
    void minOrder() {
        ValidationResult r = run("400", List.of("P10"), byCode(valid("P10", DiscountType.PERCENT, "10", null, "500", false)));
        assertEquals("MIN_ORDER_NOT_MET", reason(r, 0));
    }

    @Test @DisplayName("minimum order exactly met is accepted")
    void minOrderBoundary() {
        ValidationResult r = run("500", List.of("P10"), byCode(valid("P10", DiscountType.PERCENT, "10", null, "500", false)));
        assertEquals("OK", reason(r, 0));
    }

    @Test @DisplayName("expired coupon")
    void expired() {
        Coupon c = coupon("OLD", DiscountType.PERCENT, "5", null, "0", true, NOW.minusDays(9), NOW.minusDays(1));
        assertEquals("COUPON_EXPIRED", reason(run("1000", List.of("OLD"), byCode(c)), 0));
    }

    @Test @DisplayName("coupon not yet valid")
    void notYetValid() {
        Coupon c = coupon("FUT", DiscountType.PERCENT, "5", null, "0", true, NOW.plusDays(1), NOW.plusDays(9));
        assertEquals("COUPON_NOT_YET_VALID", reason(run("1000", List.of("FUT"), byCode(c)), 0));
    }

    @Test @DisplayName("inactive coupon")
    void inactive() {
        Coupon base = valid("OFF", DiscountType.PERCENT, "5", null, "0", true);
        Coupon off = new Coupon(1, "OFF", "", base.type(), base.value(), null, base.minOrderAmount(), base.validFrom(),
                base.validTo(), 1, null, true, false, Set.of());
        assertEquals("COUPON_INACTIVE", reason(run("1000", List.of("OFF"), byCode(off)), 0));
    }

    @Test @DisplayName("unknown coupon code")
    void unknown() {
        assertEquals("COUPON_NOT_FOUND", reason(run("1000", List.of("NOPE"), byCode()), 0));
    }

    // ---------------------------------------------------------------- usage limits
    @Test @DisplayName("per-user limit reached")
    void perUserLimit() {
        Coupon c = valid("P10", DiscountType.PERCENT, "10", null, "0", false);
        ValidationResult r = run("1000", List.of("P10"), byCode(c), Map.of("P10", 1), Map.of());
        assertEquals("USER_LIMIT_REACHED", reason(r, 0));
    }

    @Test @DisplayName("global usage limit reached")
    void globalLimit() {
        Coupon base = valid("G", DiscountType.PERCENT, "10", null, "0", false);
        Coupon limited = new Coupon(1, "G", "", base.type(), base.value(), null, base.minOrderAmount(), base.validFrom(),
                base.validTo(), 5, 100, false, true, Set.of());
        ValidationResult r = run("1000", List.of("G"), byCode(limited), Map.of(), Map.of("G", 100));
        assertEquals("GLOBAL_LIMIT_REACHED", reason(r, 0));
    }

    // ---------------------------------------------------------------- combination rules
    @Test @DisplayName("two stackable coupons stack")
    void stackable() {
        ValidationResult r = run("1000", List.of("F200", "L100"), byCode(
                valid("F200", DiscountType.FLAT, "200", null, "0", true),
                valid("L100", DiscountType.FLAT, "100", null, "0", true)));
        assertEquals("300.00", r.totalDiscount().toPlainString());
        assertEquals("700.00", r.finalAmount().toPlainString());
    }

    @Test @DisplayName("a non-stackable coupon blocks later coupons")
    void nonStackableBlocks() {
        ValidationResult r = run("1000", List.of("P10", "F200"), byCode(
                valid("P10", DiscountType.PERCENT, "10", "100", "0", false),
                valid("F200", DiscountType.FLAT, "200", null, "0", true)));
        assertEquals("COMBINATION_NOT_ALLOWED", reason(r, 1));
        assertEquals("100.00", r.totalDiscount().toPlainString());
    }

    @Test @DisplayName("explicit incompatibility works in both directions")
    void incompatible() {
        Coupon f200 = valid("F200", DiscountType.FLAT, "200", null, "0", true);
        Coupon e5 = coupon("E5", DiscountType.PERCENT, "5", null, "0", true, NOW.minusDays(1), NOW.plusDays(1), "F200");
        assertEquals("COMBINATION_NOT_ALLOWED", reason(run("1000", List.of("F200", "E5"), byCode(f200, e5)), 1));
        assertEquals("COMBINATION_NOT_ALLOWED", reason(run("1000", List.of("E5", "F200"), byCode(f200, e5)), 1));
    }

    @Test @DisplayName("stacked coupons are applied sequentially")
    void sequential() {
        Coupon l100 = valid("L100", DiscountType.FLAT, "100", null, "0", true);
        Coupon e5 = valid("E5", DiscountType.PERCENT, "5", null, "0", true);
        ValidationResult r = run("1000", List.of("L100", "E5"), byCode(l100, e5));
        assertEquals("145.00", r.totalDiscount().toPlainString());   // 100 + 5% of 900
        assertEquals("855.00", r.finalAmount().toPlainString());
    }

    @Test @DisplayName("the same code twice in one request is rejected the second time")
    void duplicateCode() {
        ValidationResult r = run("1000", List.of("F200", "F200"),
                byCode(valid("F200", DiscountType.FLAT, "200", null, "0", true)));
        assertEquals("DUPLICATE_CODE_IN_REQUEST", reason(r, 1));
    }

    @Test @DisplayName("a rejected coupon does not block later valid ones")
    void rejectedDoesNotBlock() {
        Coupon old = coupon("OLD", DiscountType.PERCENT, "5", null, "0", false, NOW.minusDays(9), NOW.minusDays(1));
        Coupon f200 = valid("F200", DiscountType.FLAT, "200", null, "0", true);
        ValidationResult r = run("1000", List.of("OLD", "F200"), byCode(old, f200));
        assertEquals("COUPON_EXPIRED", reason(r, 0));
        assertEquals("OK", reason(r, 1));
    }
}
