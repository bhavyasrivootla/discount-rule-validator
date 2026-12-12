package com.discountvalidator.service;

import com.discountvalidator.db.Database;
import com.discountvalidator.model.*;
import org.junit.jupiter.api.*;

import java.math.BigDecimal;
import java.sql.*;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Proves that row locking + unique keys stop over-redemption when many requests arrive at the same moment.
 *
 * Needs a real MySQL. It uses a SEPARATE database (discount_test) so your normal data is untouched.
 * Settings (all optional):  TEST_DB_URL, TEST_DB_USER, TEST_DB_PASSWORD (falls back to DB_PASSWORD).
 * If MySQL cannot be reached the tests are SKIPPED, not failed.
 */
class RedemptionConcurrencyTest {
    private static Database db;
    private static CouponService service;
    private static final String RUN = Long.toString(System.currentTimeMillis() % 1_000_000);

    @BeforeAll
    static void connect() {
        String url = env("TEST_DB_URL", "jdbc:mysql://localhost:3306/discount_test"
                + "?createDatabaseIfNotExist=true&useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC");
        String user = env("TEST_DB_USER", "root");
        String pass = env("TEST_DB_PASSWORD", env("DB_PASSWORD", ""));
        db = Database.of(url, user, pass, 0);
        try {
            db.initialize();
        } catch (Exception e) {
            Assumptions.abort("MySQL not reachable, skipping concurrency tests: " + e.getMessage());
        }
        service = new CouponService(db);
    }

    private static String env(String name, String fallback) {
        String v = System.getenv(name);
        return v == null || v.isBlank() ? fallback : v;
    }

    private static Coupon newCoupon(String code, int perUser, Integer total) {
        return new Coupon(0, code, "test", DiscountType.FLAT, new BigDecimal("50"), null, BigDecimal.ZERO,
                LocalDateTime.now().minusDays(1), LocalDateTime.now().plusDays(1), perUser, total, false, true, Set.of());
    }

    private static Cart cart(String userId) {
        return new Cart(userId, List.of(new CartItem("p", "item", new BigDecimal("1000"), 1)), new BigDecimal("1000"));
    }

    private static int redemptionRows(String code) throws SQLException {
        try (Connection c = db.get(); PreparedStatement ps = c.prepareStatement(
                "SELECT COUNT(*) FROM redemptions r JOIN coupons k ON k.id = r.coupon_id WHERE k.code = ?")) {
            ps.setString(1, code);
            try (ResultSet rs = ps.executeQuery()) { rs.next(); return rs.getInt(1); }
        }
    }

    /** Runs all tasks at the same moment and returns how many redeemed successfully. */
    private static int fireTogether(List<Callable<ValidationResult>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
        CountDownLatch ready = new CountDownLatch(tasks.size());
        CountDownLatch go = new CountDownLatch(1);
        List<Future<ValidationResult>> futures = new ArrayList<>();
        for (Callable<ValidationResult> t : tasks) {
            futures.add(pool.submit(() -> { ready.countDown(); go.await(); return t.call(); }));
        }
        ready.await();
        go.countDown();
        int success = 0;
        for (Future<ValidationResult> f : futures) {
            try { if (f.get(30, TimeUnit.SECONDS).anyApplied()) success++; }
            catch (ExecutionException e) { /* e.g. 409 ORDER_ALREADY_REDEEMED: counts as not redeemed */ }
        }
        pool.shutdownNow();
        return success;
    }

    @Test
    @DisplayName("8 parallel orders by ONE user for a 1-per-user coupon -> exactly 1 redemption")
    void perUserLimitHoldsUnderConcurrency() throws Exception {
        String code = "USERLIM" + RUN;
        service.createCoupon(newCoupon(code, 1, null));
        List<Callable<ValidationResult>> tasks = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            String order = "UL-" + RUN + "-" + i;
            tasks.add(() -> service.apply(cart("same-user"), List.of(code), order));
        }
        assertEquals(1, fireTogether(tasks));
        assertEquals(1, redemptionRows(code));
    }

    @Test
    @DisplayName("12 different users for a coupon with total limit 3 -> exactly 3 redemptions")
    void globalLimitHoldsUnderConcurrency() throws Exception {
        String code = "GLOBLIM" + RUN;
        service.createCoupon(newCoupon(code, 1, 3));
        List<Callable<ValidationResult>> tasks = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            int n = i;
            tasks.add(() -> service.apply(cart("user-" + n), List.of(code), "GL-" + RUN + "-" + n));
        }
        assertEquals(3, fireTogether(tasks));
        assertEquals(3, redemptionRows(code));
    }

    @Test
    @DisplayName("same order submitted 6 times at once -> exactly 1 redemption, others get ORDER_ALREADY_REDEEMED")
    void sameOrderCannotRedeemTwice() throws Exception {
        String code = "SAMEORD" + RUN;
        service.createCoupon(newCoupon(code, 5, null));
        String order = "SO-" + RUN;
        AtomicInteger conflicts = new AtomicInteger();
        List<Callable<ValidationResult>> tasks = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            tasks.add(() -> {
                try { return service.apply(cart("buyer"), List.of(code), order); }
                catch (ApiException e) { if (e.status() == 409) conflicts.incrementAndGet(); throw e; }
            });
        }
        assertEquals(1, fireTogether(tasks));
        assertEquals(1, redemptionRows(code));
        assertEquals(5, conflicts.get());
    }
}
