package com.discountvalidator;

import com.discountvalidator.model.*;
import com.discountvalidator.service.DiscountEngine;
import com.discountvalidator.util.Json;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;

/** Dependency-free tests (no DB needed). Run: see README ("Run the unit tests"). */
public class DiscountEngineSelfTest {
    static int failures = 0;
    static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 12, 10, 0);

    static Coupon coupon(String code, DiscountType t, String val, String max, String min, boolean stack,
                         int perUser, LocalDateTime from, LocalDateTime to, String... incompatible) {
        return new Coupon(1, code, "", t, new BigDecimal(val), max == null ? null : new BigDecimal(max),
                new BigDecimal(min), from, to, perUser, null, stack, true, Set.of(incompatible));
    }

    static Coupon ok(String code, DiscountType t, String val, String max, String min, boolean stack) {
        return coupon(code, t, val, max, min, stack, 1, NOW.minusDays(1), NOW.plusDays(1));
    }

    static Cart cart(String subtotal) { return new Cart("u1", List.of(), new BigDecimal(subtotal)); }

    static Map<String, Coupon> map(Coupon... cs) {
        Map<String, Coupon> m = new HashMap<>();
        for (Coupon c : cs) m.put(c.code(), c);
        return m;
    }

    static ValidationResult run(Cart cart, List<String> codes, Map<String, Coupon> m, Map<String, Integer> userUse) {
        return new DiscountEngine().evaluate(cart, codes, m, userUse, Map.of(), NOW);
    }

    static void check(String name, Object actual, Object expected) {
        boolean pass = Objects.equals(String.valueOf(actual), String.valueOf(expected));
        if (!pass) failures++;
        System.out.println((pass ? "PASS  " : "FAIL  ") + name + (pass ? "" : "  expected=" + expected + " actual=" + actual));
    }

    public static void main(String[] args) {
        Coupon p10 = ok("P10", DiscountType.PERCENT, "10", "100", "500", false);
        Coupon f200 = ok("F200", DiscountType.FLAT, "200", null, "0", true);
        Coupon l100 = ok("L100", DiscountType.FLAT, "100", null, "0", true);
        Coupon e5 = coupon("E5", DiscountType.PERCENT, "5", null, "0", true, 1, NOW.minusDays(1), NOW.plusDays(1), "F200");
        Coupon old = coupon("OLD", DiscountType.PERCENT, "5", null, "0", true, 1, NOW.minusDays(9), NOW.minusDays(1));
        Coupon future = coupon("FUT", DiscountType.PERCENT, "5", null, "0", true, 1, NOW.plusDays(1), NOW.plusDays(9));

        ValidationResult r = run(cart("1000"), List.of("P10"), map(p10), Map.of());
        check("percent discount capped at max (10% of 1000 = 100)", r.totalDiscount(), "100.00");

        r = run(cart("5000"), List.of("P10"), map(p10), Map.of());
        check("percent discount cap applies (10% of 5000 -> 100)", r.totalDiscount(), "100.00");

        r = run(cart("400"), List.of("P10"), map(p10), Map.of());
        check("min order not met", r.decisions().get(0).reasonCode(), "MIN_ORDER_NOT_MET");

        r = run(cart("1000"), List.of("OLD"), map(old), Map.of());
        check("expired", r.decisions().get(0).reasonCode(), "COUPON_EXPIRED");

        r = run(cart("1000"), List.of("FUT"), map(future), Map.of());
        check("not yet valid", r.decisions().get(0).reasonCode(), "COUPON_NOT_YET_VALID");

        r = run(cart("1000"), List.of("P10"), map(p10), Map.of("P10", 1));
        check("per-user limit", r.decisions().get(0).reasonCode(), "USER_LIMIT_REACHED");

        r = run(cart("1000"), List.of("NOPE"), map(p10), Map.of());
        check("unknown code", r.decisions().get(0).reasonCode(), "COUPON_NOT_FOUND");

        r = run(cart("1000"), List.of("F200", "L100"), map(f200, l100), Map.of());
        check("two stackable coupons stack", r.totalDiscount(), "300.00");
        check("final amount", r.finalAmount(), "700.00");

        r = run(cart("1000"), List.of("P10", "F200"), map(p10, f200), Map.of());
        check("non-stackable blocks 2nd coupon", r.decisions().get(1).reasonCode(), "COMBINATION_NOT_ALLOWED");
        check("only first discount counted", r.totalDiscount(), "100.00");

        r = run(cart("1000"), List.of("F200", "E5"), map(f200, e5), Map.of());
        check("explicit incompatibility (either direction)", r.decisions().get(1).reasonCode(), "COMBINATION_NOT_ALLOWED");

        r = run(cart("1000"), List.of("L100", "E5"), map(l100, e5), Map.of());
        check("sequential: 100 flat then 5% of 900 = 45", r.totalDiscount(), "145.00");

        r = run(cart("150"), List.of("F200"), map(f200), Map.of());
        check("discount never exceeds subtotal", r.finalAmount(), "0.00");

        r = run(cart("1000"), List.of("F200", "F200"), map(f200), Map.of());
        check("duplicate code in request", r.decisions().get(1).reasonCode(), "DUPLICATE_CODE_IN_REQUEST");

        Object parsed = Json.parse("{\"a\":[1,2.5,\"x\\n\\u0041\"],\"b\":{\"c\":null,\"d\":true}}");
        check("json round trip", Json.write(parsed), "{\"a\":[1,2.5,\"x\\nA\"],\"b\":{\"c\":null,\"d\":true}}");

        System.out.println(failures == 0 ? "\nALL TESTS PASSED" : "\n" + failures + " TEST(S) FAILED");
        if (failures > 0) System.exit(1);
    }
}
