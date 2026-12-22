package com.discountvalidator.service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.discountvalidator.db.Database;
import com.discountvalidator.model.Cart;
import com.discountvalidator.model.CartItem;
import com.discountvalidator.model.Coupon;
import com.discountvalidator.model.DiscountType;

/** Needs MySQL like RedemptionConcurrencyTest (same TEST_DB_* settings). Skipped if it cannot connect. */
class AuditTrailTest {
    private static CouponService service;
    private static final String RUN = Long.toString(System.currentTimeMillis() % 1_000_000);

    @BeforeAll
    static void connect() {
        String url = env("TEST_DB_URL", "jdbc:mysql://localhost:3306/discount_test"
                + "?createDatabaseIfNotExist=true&useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC");
        String user = env("TEST_DB_USER", "root");
        String pass = env("TEST_DB_PASSWORD", env("DB_PASSWORD", ""));
        Database db = Database.of(url, user, pass, 0);
        try {
            db.initialize();
        } catch (Exception e) {
            Assumptions.abort("MySQL not reachable, skipping audit tests: " + e.getMessage());
        }
        service = new CouponService(db);
    }

    private static String env(String name, String fallback) {
        String v = System.getenv(name);
        return v == null || v.isBlank() ? fallback : v;
    }

    private static Coupon newCoupon(String code) {
        return new Coupon(0, code, "test", DiscountType.FLAT, new BigDecimal("50"), null, BigDecimal.ZERO,
                LocalDateTime.now().minusDays(1), LocalDateTime.now().plusDays(1), 5, null, true, true, Set.of());
    }

    private static Cart cart(String userId) {
        return new Cart(userId, List.of(new CartItem("p", "item", new BigDecimal("1000"), 1)), new BigDecimal("1000"));
    }

    @Test
    @DisplayName("accepted and rejected coupons are both recorded with their reasons")
    void acceptedAndRejectedAreRecorded() {
        String code = "AUD" + RUN;
        String order = "AUD-" + RUN + "-1";
        service.createCoupon(newCoupon(code));
        service.apply(cart("audit-user"), List.of(code, "NOPE" + RUN), order);

        List<Map<String, Object>> rows = service.auditOf(order);
        assertEquals(1, rows.size());
        Map<String, Object> row = rows.get(0);
        assertEquals("audit-user", row.get("userId"));
        assertEquals(Boolean.TRUE, row.get("redeemed"));
        assertEquals(0, new BigDecimal("950.00").compareTo((BigDecimal) row.get("finalAmount")));

        List<?> coupons = (List<?>) row.get("coupons");
        assertEquals(2, coupons.size());
        Map<?, ?> accepted = (Map<?, ?>) coupons.get(0);
        assertEquals(code, accepted.get("code"));
        assertEquals(Boolean.TRUE, accepted.get("applied"));
        Map<?, ?> rejected = (Map<?, ?>) coupons.get(1);
        assertEquals("COUPON_NOT_FOUND", rejected.get("reasonCode"));
    }

    @Test
    @DisplayName("an attempt where every coupon is rejected is still recorded")
    void fullyRejectedAttemptIsRecorded() {
        String order = "AUD-" + RUN + "-2";
        service.apply(cart("audit-user-2"), List.of("NOPE" + RUN), order);

        List<Map<String, Object>> rows = service.auditOf(order);
        assertEquals(1, rows.size());
        assertEquals(Boolean.FALSE, rows.get(0).get("redeemed"));
        Map<?, ?> only = (Map<?, ?>) ((List<?>) rows.get(0).get("coupons")).get(0);
        assertEquals("COUPON_NOT_FOUND", only.get("reasonCode"));
    }

    @Test
    @DisplayName("unknown order has no audit rows")
    void unknownOrderHasNoRows() {
        assertTrue(service.auditOf("DOES-NOT-EXIST-" + RUN).isEmpty());
    }
}