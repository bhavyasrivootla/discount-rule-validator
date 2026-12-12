package com.discountvalidator.db;

import com.discountvalidator.model.Redemption;

import java.math.BigDecimal;
import java.sql.*;
import java.time.LocalDateTime;
import java.util.*;

public final class RedemptionDao {

    /** coupon code (UPPER) -> number of times THIS user redeemed it. */
    public Map<String, Integer> countByUser(Connection c, String userId, Collection<String> codes) throws SQLException {
        Map<String, Integer> out = new HashMap<>();
        if (codes.isEmpty()) return out;
        String sql = "SELECT c.code, COUNT(*) AS n FROM redemptions r JOIN coupons c ON c.id = r.coupon_id "
                + "WHERE r.user_id = ? AND c.code IN (" + CouponDao.placeholders(codes.size()) + ") GROUP BY c.code";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, userId);
            int i = 2;
            for (String code : codes) ps.setString(i++, code);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.put(rs.getString(1).toUpperCase(Locale.ROOT), rs.getInt(2));
            }
        }
        return out;
    }

    /** coupon code (UPPER) -> total redemptions by all users. */
    public Map<String, Integer> countTotal(Connection c, Collection<String> codes) throws SQLException {
        Map<String, Integer> out = new HashMap<>();
        if (codes.isEmpty()) return out;
        String sql = "SELECT c.code, COUNT(*) AS n FROM redemptions r JOIN coupons c ON c.id = r.coupon_id "
                + "WHERE c.code IN (" + CouponDao.placeholders(codes.size()) + ") GROUP BY c.code";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            int i = 1;
            for (String code : codes) ps.setString(i++, code);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.put(rs.getString(1).toUpperCase(Locale.ROOT), rs.getInt(2));
            }
        }
        return out;
    }

    public boolean existsForOrder(Connection c, String orderId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM redemptions WHERE order_id = ? LIMIT 1")) {
            ps.setString(1, orderId);
            try (ResultSet rs = ps.executeQuery()) { return rs.next(); }
        }
    }

    public void insert(Connection c, long couponId, String userId, String orderId, BigDecimal discount,
                       BigDecimal subtotal) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO redemptions (coupon_id, user_id, order_id, discount_amount, cart_subtotal, redeemed_at) "
                        + "VALUES (?,?,?,?,?,?)")) {
            ps.setLong(1, couponId);
            ps.setString(2, userId);
            ps.setString(3, orderId);
            ps.setBigDecimal(4, discount);
            ps.setBigDecimal(5, subtotal);
            ps.setObject(6, LocalDateTime.now());
            ps.executeUpdate();
        }
    }

    public List<Redemption> findByUser(Connection c, String userId) throws SQLException {
        List<Redemption> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT r.id, c.code, r.user_id, r.order_id, r.discount_amount, r.cart_subtotal, r.redeemed_at "
                        + "FROM redemptions r JOIN coupons c ON c.id = r.coupon_id WHERE r.user_id = ? ORDER BY r.id DESC")) {
            ps.setString(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next())
                    out.add(new Redemption(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                            rs.getBigDecimal(5), rs.getBigDecimal(6), rs.getObject(7, LocalDateTime.class)));
            }
        }
        return out;
    }
}
