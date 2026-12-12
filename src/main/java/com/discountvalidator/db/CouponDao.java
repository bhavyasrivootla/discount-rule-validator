package com.discountvalidator.db;

import com.discountvalidator.model.Coupon;
import com.discountvalidator.model.DiscountType;

import java.sql.*;
import java.time.LocalDateTime;
import java.util.*;

public final class CouponDao {
    private static final String COLS = "id, code, description, discount_type, discount_value, max_discount_amount, "
            + "min_order_amount, valid_from, valid_to, per_user_limit, total_usage_limit, stackable, active";

    /** Loads coupons by code (keys are UPPER-CASE codes). With lock=true rows are locked (SELECT ... FOR UPDATE). */
    public Map<String, Coupon> findByCodes(Connection c, Collection<String> codes, boolean lock) throws SQLException {
        Map<String, Coupon> out = new LinkedHashMap<>();
        if (codes.isEmpty()) return out;
        String sql = "SELECT " + COLS + " FROM coupons WHERE code IN (" + placeholders(codes.size()) + ") ORDER BY id"
                + (lock ? " FOR UPDATE" : "");
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            int i = 1;
            for (String code : codes) ps.setString(i++, code);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) { Coupon cp = map(rs); out.put(cp.code().toUpperCase(Locale.ROOT), cp); }
            }
        }
        return attachIncompatibilities(c, out);
    }

    public List<Coupon> findAll(Connection c) throws SQLException {
        Map<String, Coupon> out = new LinkedHashMap<>();
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT " + COLS + " FROM coupons ORDER BY id")) {
            while (rs.next()) { Coupon cp = map(rs); out.put(cp.code().toUpperCase(Locale.ROOT), cp); }
        }
        return new ArrayList<>(attachIncompatibilities(c, out).values());
    }

    public Optional<Coupon> findByCode(Connection c, String code) throws SQLException {
        return Optional.ofNullable(findByCodes(c, List.of(code), false).get(code.toUpperCase(Locale.ROOT)));
    }

    /** Inserts a coupon (and its incompatibility links). Throws SQLException 1062 on duplicate code. */
    public long insert(Connection c, Coupon cp) throws SQLException {
        String sql = "INSERT INTO coupons (code, description, discount_type, discount_value, max_discount_amount, "
                + "min_order_amount, valid_from, valid_to, per_user_limit, total_usage_limit, stackable, active) "
                + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?)";
        long id;
        try (PreparedStatement ps = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, cp.code());
            ps.setString(2, cp.description());
            ps.setString(3, cp.type().name());
            ps.setBigDecimal(4, cp.value());
            ps.setBigDecimal(5, cp.maxDiscount());
            ps.setBigDecimal(6, cp.minOrderAmount());
            ps.setObject(7, cp.validFrom());
            ps.setObject(8, cp.validTo());
            ps.setInt(9, cp.perUserLimit());
            if (cp.totalUsageLimit() == null) ps.setNull(10, Types.INTEGER); else ps.setInt(10, cp.totalUsageLimit());
            ps.setBoolean(11, cp.stackable());
            ps.setBoolean(12, cp.active());
            ps.executeUpdate();
            try (ResultSet k = ps.getGeneratedKeys()) { k.next(); id = k.getLong(1); }
        }
        for (String other : cp.incompatibleWith()) {
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT IGNORE INTO coupon_incompatibilities (coupon_id, incompatible_coupon_id) "
                            + "SELECT ?, id FROM coupons WHERE code = ?")) {
                ps.setLong(1, id);
                ps.setString(2, other);
                if (ps.executeUpdate() == 0)
                    throw new IllegalArgumentException("incompatibleWith references unknown coupon: " + other);
            }
        }
        return id;
    }

    public boolean deactivate(Connection c, String code) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("UPDATE coupons SET active = FALSE WHERE code = ?")) {
            ps.setString(1, code);
            return ps.executeUpdate() > 0;
        }
    }

    // ------------------------------------------------------------------ helpers
    private Map<String, Coupon> attachIncompatibilities(Connection c, Map<String, Coupon> coupons) throws SQLException {
        if (coupons.isEmpty()) return coupons;
        Map<String, Set<String>> inc = new HashMap<>();
        String in = placeholders(coupons.size());
        String sql = "SELECT a.code AS c1, b.code AS c2 FROM coupon_incompatibilities i "
                + "JOIN coupons a ON a.id = i.coupon_id JOIN coupons b ON b.id = i.incompatible_coupon_id "
                + "WHERE a.code IN (" + in + ") OR b.code IN (" + in + ")";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            int i = 1;
            for (int pass = 0; pass < 2; pass++) for (String code : coupons.keySet()) ps.setString(i++, code);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {   // relation is symmetric
                    String a = rs.getString("c1").toUpperCase(Locale.ROOT), b = rs.getString("c2").toUpperCase(Locale.ROOT);
                    inc.computeIfAbsent(a, k -> new HashSet<>()).add(b);
                    inc.computeIfAbsent(b, k -> new HashSet<>()).add(a);
                }
            }
        }
        Map<String, Coupon> out = new LinkedHashMap<>();
        coupons.forEach((k, v) -> out.put(k, v.withIncompatible(Collections.unmodifiableSet(inc.getOrDefault(k, Set.of())))));
        return out;
    }

    private Coupon map(ResultSet rs) throws SQLException {
        int total = rs.getInt("total_usage_limit");
        Integer totalLimit = rs.wasNull() ? null : total;
        return new Coupon(rs.getLong("id"), rs.getString("code"), rs.getString("description"),
                DiscountType.valueOf(rs.getString("discount_type")), rs.getBigDecimal("discount_value"),
                rs.getBigDecimal("max_discount_amount"), rs.getBigDecimal("min_order_amount"),
                rs.getObject("valid_from", LocalDateTime.class), rs.getObject("valid_to", LocalDateTime.class),
                rs.getInt("per_user_limit"), totalLimit, rs.getBoolean("stackable"), rs.getBoolean("active"), Set.of());
    }

    static String placeholders(int n) {
        return String.join(",", Collections.nCopies(n, "?"));
    }
}
