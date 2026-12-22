package com.discountvalidator.service;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.discountvalidator.db.AuditDao;
import com.discountvalidator.db.CouponDao;
import com.discountvalidator.db.Database;
import com.discountvalidator.db.RedemptionDao;
import com.discountvalidator.model.ApiException;
import com.discountvalidator.model.Cart;
import com.discountvalidator.model.Coupon;
import com.discountvalidator.model.CouponDecision;
import com.discountvalidator.model.EvaluationMode;
import com.discountvalidator.model.Redemption;
import com.discountvalidator.model.ValidationResult;

/** Orchestrates DAOs + rule engine. Owns transactions. */
public final class CouponService {
    private static final int MAX_CODES = 10;

    private final Database db;
    private final CouponDao coupons = new CouponDao();
    private final RedemptionDao redemptions = new RedemptionDao();
        private final AuditDao audit = new AuditDao();
    private final DiscountEngine engine = new DiscountEngine();

    public CouponService(Database db) {
        this.db = db;
    }

    /** Dry run: evaluates every rule, persists nothing. */
    public ValidationResult validate(Cart cart, List<String> rawCodes) {
        return validate(cart, rawCodes, EvaluationMode.FIRST_VALID);
    }

    public ValidationResult validate(Cart cart, List<String> rawCodes, EvaluationMode mode) {
        List<String> codes = normalize(rawCodes, mode);
        try (Connection c = db.get()) {
            return evaluate(c, cart, codes, false, null, mode);
        } catch (SQLException e) {
            throw dbError(e);
        }
    }

    /**
     * Validates and records redemptions atomically. Coupon rows are locked (SELECT
     * ... FOR UPDATE) before usage
     * counts are read, so two concurrent checkouts cannot both squeeze past a usage
     * limit.
     * An order id can be redeemed only once (also enforced by a UNIQUE key).
     */
    public ValidationResult apply(Cart cart, List<String> rawCodes, String orderId) {
        return apply(cart, rawCodes, orderId, EvaluationMode.FIRST_VALID);
    }

    public ValidationResult apply(Cart cart, List<String> rawCodes, String orderId, EvaluationMode mode) {
        List<String> codes = normalize(rawCodes, mode);
        try (Connection c = db.get()) {
            c.setAutoCommit(false);
            c.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
            try {
                ValidationResult result = evaluate(c, cart, codes, true, orderId, mode);
                for (CouponDecision d : result.decisions()) {
                    if (d.applied())
                        redemptions.insert(c, d.couponId(), cart.userId(), orderId, d.discount(), result.subtotal());
                }
                audit.insert(c, orderId, cart.userId(), mode, codes, result);
                c.commit();
                return result;
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            }
        } catch (SQLException e) {
            throw dbError(e);
        }
    }

    public Coupon createCoupon(Coupon coupon) {
        try (Connection c = db.get()) {
            c.setAutoCommit(false);
            try {
                coupons.insert(c, coupon);
                c.commit();
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            }
            return coupons.findByCode(c, coupon.code()).orElseThrow();
        } catch (SQLException e) {
            if (e.getErrorCode() == 1062)
                throw new ApiException(409, "COUPON_ALREADY_EXISTS", "Coupon code already exists: " + coupon.code());
            throw dbError(e);
        } catch (IllegalArgumentException e) {
            throw new ApiException(400, "VALIDATION_ERROR", e.getMessage());
        }
    }

    public List<Coupon> listCoupons() {
        try (Connection c = db.get()) {
            return coupons.findAll(c);
        } catch (SQLException e) {
            throw dbError(e);
        }
    }

    public Coupon getCoupon(String code) {
        try (Connection c = db.get()) {
            return coupons.findByCode(c, code.trim())
                    .orElseThrow(() -> new ApiException(404, "COUPON_NOT_FOUND", "No coupon with code " + code));
        } catch (SQLException e) {
            throw dbError(e);
        }
    }

    public void deactivateCoupon(String code) {
        try (Connection c = db.get()) {
            if (!coupons.deactivate(c, code.trim()))
                throw new ApiException(404, "COUPON_NOT_FOUND", "No coupon with code " + code);
        } catch (SQLException e) {
            throw dbError(e);
        }
    }

    public List<Redemption> redemptionsOf(String userId) {
        try (Connection c = db.get()) {
            return redemptions.findByUser(c, userId);
        } catch (SQLException e) {
            throw dbError(e);
        }
    }
        public List<Map<String, Object>> auditOf(String orderId) {
        try (Connection c = db.get()) {
            return audit.findByOrder(c, orderId);
        } catch (SQLException e) {
            throw dbError(e);
        }
    }

    // ------------------------------------------------------------------ internals
    private ValidationResult evaluate(Connection c, Cart cart, List<String> codes, boolean lock, String orderId,
            EvaluationMode mode) throws SQLException {
        Set<String> distinct = new LinkedHashSet<>(codes);
        Map<String, Coupon> found = coupons.findByCodes(c, distinct, lock); // locks first, then reads usage
        if (orderId != null && redemptions.existsForOrder(c, orderId))
            throw new ApiException(409, "ORDER_ALREADY_REDEEMED", "Order " + orderId + " has already redeemed coupons");
        Map<String, Integer> userUsage = redemptions.countByUser(c, cart.userId(), found.keySet());
        Map<String, Integer> totalUsage = redemptions.countTotal(c, found.keySet());
        LocalDateTime now = LocalDateTime.now();
        return mode == EvaluationMode.BEST
                ? engine.evaluateBest(cart, codes, found, userUsage, totalUsage, now)
                : engine.evaluate(cart, codes, found, userUsage, totalUsage, now);
    }

    private static List<String> normalize(List<String> raw, EvaluationMode mode) {
        if (raw == null || raw.isEmpty())
            throw new ApiException(400, "VALIDATION_ERROR", "couponCodes must contain at least one code");
        if (raw.size() > MAX_CODES)
            throw new ApiException(400, "VALIDATION_ERROR", "At most " + MAX_CODES + " coupon codes per request");
        List<String> out = new ArrayList<>();
        for (String s : raw) {
            if (s == null || s.isBlank())
                throw new ApiException(400, "VALIDATION_ERROR", "Coupon codes must not be blank");
            out.add(s.trim().toUpperCase(Locale.ROOT));
        }
        if (mode == EvaluationMode.BEST && new HashSet<>(out).size() > DiscountEngine.MAX_BEST_CODES)
            throw new ApiException(400, "VALIDATION_ERROR",
                    "BEST mode supports at most " + DiscountEngine.MAX_BEST_CODES + " different coupon codes");
        return out;
    }

    private static ApiException dbError(SQLException e) {
        if (e.getErrorCode() == 1062) // duplicate key: same order/coupon redeemed concurrently
            return new ApiException(409, "ORDER_ALREADY_REDEEMED",
                    "This order has already redeemed one of these coupons");
        e.printStackTrace();
        return new ApiException(500, "DATABASE_ERROR", "Database error: " + e.getMessage());
    }
}