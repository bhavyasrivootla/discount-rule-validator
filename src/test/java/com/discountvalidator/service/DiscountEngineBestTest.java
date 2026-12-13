package com.discountvalidator.service;

import com.discountvalidator.model.*;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Tests for BEST mode (evaluateBest): no database, no HTTP. */
class DiscountEngineBestTest {
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 12, 10, 0);
    private final DiscountEngine engine = new DiscountEngine();

    private static Coupon coupon(String code, DiscountType type, String value, String max, String min,
            boolean stackable, LocalDateTime from, LocalDateTime to, String... incompatible) {
        return new Coupon(1, code, "", type, new BigDecimal(value), max == null ? null : new BigDecimal(max),
                new BigDecimal(min), from, to, 1, null, stackable, true, Set.of(incompatible));
    }

    private static Coupon valid(String code, DiscountType type, String value, String max, String min,
            boolean stackable, String... incompatible) {
        return coupon(code, type, value, max, min, stackable, NOW.minusDays(1), NOW.plusDays(1), incompatible);
    }

    private static Map<String, Coupon> byCode(Coupon... coupons) {
        Map<String, Coupon> m = new HashMap<>();
        for (Coupon c : coupons)
            m.put(c.code(), c);
        return m;
    }

    private ValidationResult best(String subtotal, List<String> codes, Coupon... coupons) {
        return engine.evaluateBest(new Cart("u1", List.of(), new BigDecimal(subtotal)), codes, byCode(coupons),
                Map.of(), Map.of(), NOW);
    }

    private ValidationResult first(String subtotal, List<String> codes, Coupon... coupons) {
        return engine.evaluate(new Cart("u1", List.of(), new BigDecimal(subtotal)), codes, byCode(coupons),
                Map.of(), Map.of(), NOW);
    }

    private static CouponDecision decision(ValidationResult r, String code) {
        return r.decisions().stream().filter(d -> d.code().equals(code)).findFirst().orElseThrow();
    }

    private final Coupon welcome10 = valid("WELCOME10", DiscountType.PERCENT, "10", "100", "500", false);
    private final Coupon flat200 = valid("FLAT200", DiscountType.FLAT, "200", null, "1500", true, "EXTRA5");
    private final Coupon loyal100 = valid("LOYAL100", DiscountType.FLAT, "100", null, "0", true);
    private final Coupon extra5 = valid("EXTRA5", DiscountType.PERCENT, "5", null, "0", true, "FLAT200");

    @Test
    @DisplayName("BEST beats FIRST_VALID when the first code is a weaker non-stackable coupon")
    void bestBeatsFirstValid() {
        List<String> codes = List.of("WELCOME10", "FLAT200");
        assertEquals("100.00", first("2500", codes, welcome10, flat200).totalDiscount().toPlainString());

        ValidationResult r = best("2500", codes, welcome10, flat200);
        assertEquals("200.00", r.totalDiscount().toPlainString());
        assertEquals("2300.00", r.finalAmount().toPlainString());
        assertTrue(decision(r, "FLAT200").applied());
        assertEquals("NOT_IN_BEST_COMBINATION", decision(r, "WELCOME10").reasonCode());
    }

    @Test
    @DisplayName("BEST picks the best application order (percent before flat)")
    void bestOrder() {
        ValidationResult r = best("1000", List.of("LOYAL100", "EXTRA5"), loyal100, extra5);
        assertEquals("150.00", r.totalDiscount().toPlainString());
        assertEquals("EXTRA5", r.decisions().get(0).code());
        assertEquals("LOYAL100", r.decisions().get(1).code());
    }

    @Test
    @DisplayName("BEST respects incompatibility and keeps the strongest legal mix")
    void bestWithIncompatibility() {
        ValidationResult r = best("1000", List.of("FLAT200", "EXTRA5", "LOYAL100"), flat200, extra5, loyal100);
        assertEquals("150.00", r.totalDiscount().toPlainString());

        ValidationResult big = best("2000", List.of("FLAT200", "EXTRA5", "LOYAL100"), flat200, extra5, loyal100);
        assertEquals("300.00", big.totalDiscount().toPlainString());
        assertTrue(decision(big, "FLAT200").applied());
        assertTrue(decision(big, "LOYAL100").applied());
        assertFalse(decision(big, "EXTRA5").applied());
    }

    @Test
    @DisplayName("invalid coupons keep their own rejection reason in BEST mode")
    void individualReasonsKept() {
        Coupon old = coupon("OLD", DiscountType.PERCENT, "50", null, "0", true, NOW.minusDays(9), NOW.minusDays(1));
        ValidationResult r = best("1000", List.of("OLD", "NOPE", "LOYAL100", "LOYAL100"), old, loyal100);
        assertEquals("COUPON_EXPIRED", decision(r, "OLD").reasonCode());
        assertEquals("COUPON_NOT_FOUND", decision(r, "NOPE").reasonCode());
        assertEquals("100.00", r.totalDiscount().toPlainString());
        assertEquals(1, r.decisions().stream().filter(d -> d.code().equals("LOYAL100") && !d.applied()).count());
    }

    @Test
    @DisplayName("nothing valid -> zero discount, nothing applied")
    void nothingValid() {
        ValidationResult r = best("100", List.of("WELCOME10"), welcome10);
        assertEquals("0.00", r.totalDiscount().toPlainString());
        assertEquals("100.00", r.finalAmount().toPlainString());
        assertFalse(r.anyApplied());
    }

    @Test
    @DisplayName("BEST is never worse than FIRST_VALID, whatever order the codes are sent in")
    void neverWorseForAnyOrder() {
        List<Coupon> all = List.of(welcome10, flat200, loyal100, extra5);
        List<String> names = List.of("WELCOME10", "FLAT200", "LOYAL100", "EXTRA5");
        BigDecimal bestTotal = best("2500", names, all.toArray(new Coupon[0])).totalDiscount();
        permutations(new ArrayList<>(names), 0, perm -> {
            BigDecimal f = first("2500", perm, all.toArray(new Coupon[0])).totalDiscount();
            assertTrue(bestTotal.compareTo(f) >= 0, "BEST " + bestTotal + " < FIRST_VALID " + f + " for " + perm);
            assertEquals(bestTotal, best("2500", perm, all.toArray(new Coupon[0])).totalDiscount());
        });
    }

    private static void permutations(List<String> list, int k, java.util.function.Consumer<List<String>> visit) {
        if (k == list.size()) {
            visit.accept(new ArrayList<>(list));
            return;
        }
        for (int i = k; i < list.size(); i++) {
            Collections.swap(list, k, i);
            permutations(list, k + 1, visit);
            Collections.swap(list, k, i);
        }
    }
}