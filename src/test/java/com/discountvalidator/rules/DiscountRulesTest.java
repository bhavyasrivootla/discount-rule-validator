package com.discountvalidator.rules;

import com.discountvalidator.model.Coupon;
import com.discountvalidator.model.DiscountType;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** One focused test group per rule class. Each test changes only the field it cares about. */
class DiscountRulesTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 6, 15, 12, 0);

    // ---------- helpers ----------

    private static final class CouponBuilder {
        String code = "TEST10";
        BigDecimal minOrder = BigDecimal.ZERO;
        LocalDateTime from = NOW.minusDays(10);
        LocalDateTime to = NOW.plusDays(10);
        int perUserLimit = 1;
        Integer totalLimit = null;
        boolean stackable = true;
        boolean active = true;
        Set<String> incompatible = Set.of();

        CouponBuilder code(String v) { code = v; return this; }
        CouponBuilder minOrder(String v) { minOrder = new BigDecimal(v); return this; }
        CouponBuilder window(LocalDateTime f, LocalDateTime t) { from = f; to = t; return this; }
        CouponBuilder perUserLimit(int v) { perUserLimit = v; return this; }
        CouponBuilder totalLimit(Integer v) { totalLimit = v; return this; }
        CouponBuilder stackable(boolean v) { stackable = v; return this; }
        CouponBuilder active(boolean v) { active = v; return this; }
        CouponBuilder incompatible(String... codes) { incompatible = Set.of(codes); return this; }

        Coupon build() {
            return new Coupon(1L, code, "test coupon", DiscountType.FLAT, new BigDecimal("100"), null,
                    minOrder, from, to, perUserLimit, totalLimit, stackable, active, incompatible);
        }
    }

    private static CouponBuilder coupon() {
        return new CouponBuilder();
    }

    private static RuleContext ctx(String subtotal) {
        return new RuleContext(new BigDecimal(subtotal), Map.of(), Map.of(), NOW);
    }

    private static RuleContext ctxWithUsage(Map<String, Integer> user, Map<String, Integer> total) {
        return new RuleContext(new BigDecimal("1000.00"), user, total, NOW);
    }

    private static void assertRejected(Optional<Rejection> result, String expectedCode) {
        assertTrue(result.isPresent(), "expected a rejection but the rule passed");
        assertEquals(expectedCode, result.get().reasonCode());
        assertFalse(result.get().message().isBlank());
    }

    // ---------- ActiveRule ----------

    @Test
    void activeRule_passesForActiveCoupon() {
        assertTrue(new ActiveRule().check(coupon().active(true).build(), ctx("1000")).isEmpty());
    }

    @Test
    void activeRule_rejectsInactiveCoupon() {
        assertRejected(new ActiveRule().check(coupon().active(false).build(), ctx("1000")), "COUPON_INACTIVE");
    }

    // ---------- ValidityWindowRule ----------

    @Test
    void validityWindow_passesInsideWindow() {
        assertTrue(new ValidityWindowRule().check(coupon().build(), ctx("1000")).isEmpty());
    }

    @Test
    void validityWindow_rejectsBeforeStart() {
        Coupon c = coupon().window(NOW.plusDays(1), NOW.plusDays(5)).build();
        assertRejected(new ValidityWindowRule().check(c, ctx("1000")), "COUPON_NOT_YET_VALID");
    }

    @Test
    void validityWindow_rejectsAfterEnd() {
        Coupon c = coupon().window(NOW.minusDays(5), NOW.minusDays(1)).build();
        assertRejected(new ValidityWindowRule().check(c, ctx("1000")), "COUPON_EXPIRED");
    }

    @Test
    void validityWindow_boundariesAreInclusive() {
        assertTrue(new ValidityWindowRule().check(coupon().window(NOW, NOW.plusDays(1)).build(), ctx("1000")).isEmpty());
        assertTrue(new ValidityWindowRule().check(coupon().window(NOW.minusDays(1), NOW).build(), ctx("1000")).isEmpty());
    }

    // ---------- MinOrderAmountRule ----------

    @Test
    void minOrder_rejectsWhenSubtotalBelowMinimum() {
        Coupon c = coupon().minOrder("500").build();
        assertRejected(new MinOrderAmountRule().check(c, ctx("499.99")), "MIN_ORDER_NOT_MET");
    }

    @Test
    void minOrder_passesWhenSubtotalEqualsMinimum() {
        Coupon c = coupon().minOrder("500").build();
        assertTrue(new MinOrderAmountRule().check(c, ctx("500.00")).isEmpty());
    }

    @Test
    void minOrder_messageMentionsBothAmounts() {
        Coupon c = coupon().minOrder("500").build();
        String msg = new MinOrderAmountRule().check(c, ctx("100.00")).orElseThrow().message();
        assertTrue(msg.contains("500") && msg.contains("100.00"), msg);
    }

    // ---------- PerUserLimitRule ----------

    @Test
    void perUserLimit_passesWhenBelowLimit() {
        Coupon c = coupon().perUserLimit(2).build();
        assertTrue(new PerUserLimitRule().check(c, ctxWithUsage(Map.of("TEST10", 1), Map.of())).isEmpty());
    }

    @Test
    void perUserLimit_rejectsWhenLimitReached() {
        Coupon c = coupon().perUserLimit(2).build();
        assertRejected(new PerUserLimitRule().check(c, ctxWithUsage(Map.of("TEST10", 2), Map.of())),
                "USER_LIMIT_REACHED");
    }

    @Test
    void perUserLimit_passesForNeverUsedCoupon() {
        assertTrue(new PerUserLimitRule().check(coupon().perUserLimit(1).build(), ctx("1000")).isEmpty());
    }

    // ---------- GlobalUsageLimitRule ----------

    @Test
    void globalLimit_nullMeansUnlimited() {
        Coupon c = coupon().totalLimit(null).build();
        assertTrue(new GlobalUsageLimitRule().check(c, ctxWithUsage(Map.of(), Map.of("TEST10", 999999))).isEmpty());
    }

    @Test
    void globalLimit_passesBelowLimit() {
        Coupon c = coupon().totalLimit(100).build();
        assertTrue(new GlobalUsageLimitRule().check(c, ctxWithUsage(Map.of(), Map.of("TEST10", 99))).isEmpty());
    }

    @Test
    void globalLimit_rejectsWhenLimitReached() {
        Coupon c = coupon().totalLimit(100).build();
        assertRejected(new GlobalUsageLimitRule().check(c, ctxWithUsage(Map.of(), Map.of("TEST10", 100))),
                "GLOBAL_LIMIT_REACHED");
    }

    // ---------- StackableRule ----------

    @Test
    void stackable_passesWhenBothStackable() {
        Coupon a = coupon().code("A").stackable(true).build();
        Coupon b = coupon().code("B").stackable(true).build();
        assertTrue(new StackableRule().check(b, a).isEmpty());
    }

    @Test
    void stackable_rejectsWhenAcceptedCouponIsNotStackable() {
        Coupon accepted = coupon().code("SOLO").stackable(false).build();
        Coupon candidate = coupon().code("B").stackable(true).build();
        Rejection r = new StackableRule().check(candidate, accepted).orElseThrow();
        assertEquals("COMBINATION_NOT_ALLOWED", r.reasonCode());
        assertTrue(r.message().contains("SOLO"), r.message());
    }

    @Test
    void stackable_rejectsWhenCandidateIsNotStackable() {
        Coupon accepted = coupon().code("A").stackable(true).build();
        Coupon candidate = coupon().code("SOLO").stackable(false).build();
        Rejection r = new StackableRule().check(candidate, accepted).orElseThrow();
        assertEquals("COMBINATION_NOT_ALLOWED", r.reasonCode());
        assertTrue(r.message().contains("SOLO"), r.message());
    }

    // ---------- IncompatibleCouponRule ----------

    @Test
    void incompatible_passesWhenNoConflict() {
        Coupon a = coupon().code("A").build();
        Coupon b = coupon().code("B").build();
        assertTrue(new IncompatibleCouponRule().check(b, a).isEmpty());
    }

    @Test
    void incompatible_rejectsWhenCandidateListsAccepted() {
        Coupon accepted = coupon().code("A").build();
        Coupon candidate = coupon().code("B").incompatible("A").build();
        assertRejected(new IncompatibleCouponRule().check(candidate, accepted), "COMBINATION_NOT_ALLOWED");
    }

    @Test
    void incompatible_rejectsWhenAcceptedListsCandidate() {
        Coupon accepted = coupon().code("A").incompatible("B").build();
        Coupon candidate = coupon().code("B").build();
        assertRejected(new IncompatibleCouponRule().check(candidate, accepted), "COMBINATION_NOT_ALLOWED");
    }
}
